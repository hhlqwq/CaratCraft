"""仅在独立维护容器内访问Docker, 所有目标必须属于固定项目及核心服务白名单."""

import http.client
import json
import os
import re
import socket
import subprocess
from urllib.parse import quote, urlencode

PROJECT = os.environ.get("CARATCRAFT_COMPOSE_PROJECT", "platform-wxshop")
NAMES = {"mysql": "platform-mysql", "redis": "platform-redis", "platform-admin": "platform-admin",
         "platform-api": "platform-api", "nginx": "platform-nginx", "maintenance": "platform-maintenance"}
if PROJECT != "platform-wxshop":
    # 隔离验收使用独立项目及独立名称, 此配置只来自容器启动环境.
    if not PROJECT.startswith("caratcraft-platform-test-"):
        raise RuntimeError("维护项目配置不在允许范围")
    NAMES = {service: PROJECT + "-" + service for service in NAMES}


class DockerConnection(http.client.HTTPConnection):
    """通过本地Unix套接字连接Docker, 不开放守护进程网络端口."""

    def __init__(self):
        """固定连接位置与超时, 不接受外部URL."""
        super().__init__("localhost", timeout=12)

    def connect(self):
        """只连接部署时挂载的Docker套接字."""
        self.sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.sock.settimeout(self.timeout)
        self.sock.connect("/var/run/docker.sock")


def request(endpoint):
    """读取固定Docker API路径, 控制响应大小并及时释放连接."""
    connection = DockerConnection()
    try:
        connection.request("GET", "/v1.47" + endpoint)
        response = connection.getresponse()
        if response.status != 200:
            raise RuntimeError("Docker读取失败, HTTP " + str(response.status))
        data = response.read(16 * 1024 * 1024 + 1)
        if len(data) > 16 * 1024 * 1024:
            raise RuntimeError("Docker响应超出限制")
        return json.loads(data)
    finally:
        connection.close()


def inspect(service):
    """先验证固定名称和Compose归属, 不向调用方返回环境变量或挂载秘密."""
    if service not in NAMES:
        raise ValueError("服务不在维护白名单")
    data = request("/containers/" + quote(NAMES[service], safe="") + "/json")
    labels = data.get("Config", {}).get("Labels", {})
    if labels.get("com.docker.compose.project") != PROJECT or labels.get("com.docker.compose.service") != service:
        raise RuntimeError("容器项目或服务归属异常")
    return data


def prune_build_cache(identifier, days):
    """只请求 Docker 回收单条过期、未共享且未使用的构建记录."""
    if not re.fullmatch(r"[a-z0-9]{12,64}", identifier) or days != 7:
        raise ValueError("构建缓存清理范围无效")
    # Engine 把 id 转成正则, private 是布尔选择器. BuildKit 本身拒绝移除仍在用的记录.
    filters = {"id": {f"^{identifier}$": True}, "type": {"regular": True},
               "private": {}, "until": {f"{days * 24}h": True}}
    query = urlencode({"filters": json.dumps(filters)})
    connection = DockerConnection()
    try:
        connection.timeout = 60
        connection.request("POST", "/v1.47/build/prune?" + query, body=b"")
        response = connection.getresponse()
        if response.status != 200:
            raise ValueError("缓存已变化或当前 Docker 不支持定向清理")
        report = json.loads(response.read(65536))
        removed = report.get("CachesDeleted") or []
        if not removed:
            return None
        if removed != [identifier]:
            raise RuntimeError("Docker 返回的清理范围与选中缓存不一致")
        return max(0, int(report.get("SpaceReclaimed") or 0))
    finally:
        connection.close()


def run(arguments, *, input_data=None, output=None, timeout=300):
    """执行程序内构造的固定参数列表, 不接收Shell片段或输出可能含秘密的原文."""
    result = subprocess.run(arguments, input=input_data, stdout=output or subprocess.PIPE,
                            stderr=subprocess.PIPE, timeout=timeout, check=False)
    if result.returncode:
        diagnostic = re.search(rb'ERROR ([0-9]+) \(([A-Z0-9]+)\)', result.stderr or b'')
        suffix = (' MySQL=' + diagnostic.group(1).decode() + '/' + diagnostic.group(2).decode()) if diagnostic else ''
        raise RuntimeError("维护子操作失败, 退出码 " + str(result.returncode) + suffix)
    return result.stdout


def database(sql=None, output=None, restore=None):
    """通过已核验的MySQL容器执行发行清单SQL或一致性备份, 密码只来自容器内部环境."""
    inspect("mysql")
    if output is not None:
        command = 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump -uroot --default-character-set=utf8mb4 --single-transaction --routines --triggers --no-tablespaces --set-gtid-purged=OFF "$MYSQL_DATABASE"'
    else:
        command = 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --default-character-set=utf8mb4 --batch --raw --skip-column-names "$MYSQL_DATABASE"'
    if restore is not None:
        prefix = """SET @cc_restore_lock=CONCAT('cc_migrations_',LEFT(SHA2(DATABASE(),256),32));
CREATE TEMPORARY TABLE cc_restore_lock_check(ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_restore_lock_check VALUES(COALESCE(GET_LOCK(@cc_restore_lock,15),0));
SET SESSION group_concat_max_len=1048576;
SET FOREIGN_KEY_CHECKS=0;
SELECT GROUP_CONCAT(CONCAT('`',REPLACE(TABLE_NAME,'`','``'),'`')) INTO @cc_restore_tables
FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_TYPE='BASE TABLE';
CREATE TEMPORARY TABLE cc_restore_names_check(ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_restore_names_check SELECT IF(COALESCE(SUM(OCTET_LENGTH(REPLACE(TABLE_NAME,'`','``'))+3),0)<=1048576,1,0)
FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_TYPE='BASE TABLE';
SET @cc_restore_drop=IF(@cc_restore_tables IS NULL,'DO 0',CONCAT('DROP TABLE ',@cc_restore_tables));
PREPARE cc_restore_stmt FROM @cc_restore_drop;
EXECUTE cc_restore_stmt;
DEALLOCATE PREPARE cc_restore_stmt;
SET FOREIGN_KEY_CHECKS=1;
"""
        process = subprocess.Popen(["docker", "exec", "-i", NAMES["mysql"], "sh", "-c", command],
                                   stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        try:
            process.stdin.write(prefix.encode())
            with open(restore, "rb") as source:
                for block in iter(lambda: source.read(1024 * 1024), b''):
                    process.stdin.write(block)
            process.stdin.write(b'\nSELECT RELEASE_LOCK(@cc_restore_lock);\n')
            process.stdin.close()
            process.stdin = None
            process.communicate(timeout=600)
        except (OSError, subprocess.TimeoutExpired):
            process.kill()
            process.communicate()
            raise RuntimeError("数据库备份恢复未完成, 应用保持维护状态") from None
        if process.returncode:
            raise RuntimeError("数据库备份恢复失败或迁移连接尚未结束, 应用保持维护状态")
        return ""
    data = run(["docker", "exec", "-i", NAMES["mysql"], "sh", "-c", command],
               input_data=sql.encode() if sql else None, output=output, timeout=600)
    return data.decode("utf-8") if data is not None else ""


def log_lines(container, query):
    """读取已确认容器的Docker日志流, 限制报文长度且不访问Docker数据目录."""
    if not re.fullmatch(r'[a-f0-9]{64}', container):
        raise ValueError('容器标识无效')
    connection = DockerConnection()
    try:
        connection.request('GET', '/v1.47/containers/' + container + '/logs?' + query)
        response = connection.getresponse()
        if response.status != 200:
            raise RuntimeError('Docker日志不可读, HTTP ' + str(response.status))
        maximum = 4 * 1024**2
        data = response.read(maximum + 1)
        truncated = len(data) > maximum
        if data and data[0] in (1, 2):
            streams = {1: bytearray(), 2: bytearray()}
            offset = 0
            while offset + 8 <= len(data):
                stream = data[offset]
                length = int.from_bytes(data[offset + 4:offset + 8], 'big')
                end = offset + 8 + length
                if stream not in streams or end > len(data):
                    truncated = True
                    break
                streams[stream].extend(data[offset + 8:end])
                offset = end
            # 保留每个流内的原始顺序, 便于关联Java异常堆栈.
            return [line for stream in streams.values() for line in stream.split(b'\n') if line], truncated
        return data.split(b'\n'), truncated
    finally:
        connection.close()
