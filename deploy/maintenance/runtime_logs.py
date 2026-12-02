"""在维护私有卷增量保存安全日志投影, 不读取Docker宿主日志文件."""

from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
import hashlib
import fcntl
import json
import re
import shutil
import sqlite3
import time
from urllib.parse import urlencode

import docker_api
import upgrades

MAX_ROWS = 24000
MAX_HOURS = 72
KEEP_DAYS = 7
MIN_FREE = 256 * 1024**2
TRACE = re.compile(r'[0-9a-f]{32}')
STAMP = re.compile(rb'\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,9})?Z')
METHODS = {'GET', 'POST', 'PUT', 'DELETE', 'PATCH', 'HEAD', 'OPTIONS'}
LEVELS = {'DEBUG', 'INFO', 'WARN', 'ERROR', 'UNKNOWN'}
CLIENT = re.compile(r' CC_CLIENT (web|miniapp) (js-error|promise-error|request-error|resource-error) '
                    r'(platform|sys|mall|app|community|shop|diy|my|other) '
                    r'(unknown|[0-9]{1,6}(?:\.[0-9]{1,6}){2}) (ios|android|devtools|web|unknown) ([0-9a-f]{32}|-)$')
ROUTES = {'platform', 'sys', 'mall', 'custom', 'app', 'community', 'shop', 'diy', 'my'}
JAVA = re.compile(r'^\S+ \S+ (TRACE|DEBUG|INFO|WARN|ERROR)\s+(platform-admin|platform-api) ([\w.$]{1,120}) trace=([0-9a-f]{32}|-)')
SAFE_JAVA_CAUSE = re.compile(
    r'^\s+(CC_(?:UNHANDLED|DATABASE_DUPLICATE|WECHAT_REQUEST_FAILED)) '
    r'(?:cause=([A-Za-z][A-Za-z0-9]{1,79})|code=(-?\d{1,8})) site=(com\.platform\.[a-zA-Z0-9_.$<>]{1,185}:\d{1,8}|-)$')
DATABASE = re.compile(r'^\s+CC_DATABASE_FAILURE cause=([A-Za-z][A-Za-z0-9]{1,79}) '
                      r'site=(com\.platform\.[a-zA-Z0-9_.$<>]{1,185}:\d{1,8}|-) '
                      r'code=(\d{1,6}) sqlState=([A-Z0-9]{5}) '
                      r'category=(CONNECTION|CONSTRAINT|TRANSACTION|STATEMENT|DATABASE)$')
STACK = re.compile(r'^\s*(?:(?:Caused by: )?([a-zA-Z][\w.$]{2,150}(?:Exception|Error))(?::|$)|at ([\w.$]{2,200})\(([\w.$]{1,100}:\d{1,7}|Native Method|Unknown Source)\)$)')


def stamp(delta=timedelta()):
    """使用统一UTC排序及保留时间边界."""
    return (datetime.now(timezone.utc) + delta).strftime('%Y-%m-%dT%H:%M:%S.%f000Z')


def window(hours, until=None):
    """一个导出任务共用同一 UTC 边界, 窗口包含起止时间."""
    end = until if until is not None else datetime.now(timezone.utc)
    template = '%Y-%m-%dT%H:%M:%S.%f000Z'
    return (end - timedelta(hours=hours)).strftime(template), end.strftime(template)


def root():
    """创建独立私有目录, 与业务审计归档分别管理."""
    path = upgrades.STATE / 'runtime'
    path.mkdir(mode=0o700, parents=True, exist_ok=True)
    return path


@contextmanager
def database():
    """限制SQLite文件大小, 短写事务由SQLite跨进程串行处理."""
    db = sqlite3.connect(root() / 'runtime.sqlite3', timeout=4)
    db.row_factory = sqlite3.Row
    try:
        db.execute('PRAGMA max_page_count=16384')
        db.executescript('''
          CREATE TABLE IF NOT EXISTS entry (
            id TEXT PRIMARY KEY, service TEXT NOT NULL, time TEXT NOT NULL,
            level TEXT NOT NULL, trace TEXT NOT NULL, detail TEXT NOT NULL
          );
          CREATE INDEX IF NOT EXISTS entry_time ON entry(time);
          CREATE INDEX IF NOT EXISTS entry_service_time ON entry(service,time);
          CREATE TABLE IF NOT EXISTS cursor(service TEXT PRIMARY KEY, container TEXT, time TEXT, state TEXT);
        ''')
        with db:
            yield db
    finally:
        db.close()


def safe_route(value):
    """只保留固定模块, 避免路由参数、查询串或自定义路径进入持久日志."""
    if not isinstance(value, str):
        return '其他'
    parts = value.split('/')
    while parts and parts[0] in ('', 'platform-framework', 'platform-framework-api'):
        parts.pop(0)
    if not parts or parts[0] not in ROUTES:
        return '其他'
    if len(parts) > 1 and re.fullmatch(
            r'(?:platform/(?:overview|monitor|release|jobs|packages|confirm|restore|progress-ticket|logs|runtime-logs|diagnostics)'
            r'|sys/(?:login|logout|password-policy)|mall/(?:goods|order|refund)/(?:list|info|save|update|ship|retry|reconcile)'
            r'|app/(?:index|goods|customization|cart|order)/(?:newGoods|hotGoods|list|count|detail|styles|config|quote|save|checkoutQuote|submit))',
            '/'.join(parts)):
        return '/'.join(parts)
    return parts[0]


def project(service, message):
    """仅输出匹配的结构字段及固定提示, 历史非结构化原文不进入诊断包."""
    level, trace, detail = 'UNKNOWN', '', {}
    if service == 'nginx' and message.startswith('{'):
        try:
            data = json.loads(message)
            code = data.get('status')
            method = data.get('method')
            duration = data.get('seconds')
            if (not isinstance(method, str) or method not in METHODS or type(code) is not int
                    or not 100 <= code <= 599 or type(duration) not in (int, float)
                    or not 0 <= duration <= 86400):
                return None
            trace = data['trace'] if TRACE.fullmatch(str(data.get('trace'))) else ''
            level = 'ERROR' if code >= 500 else ('WARN' if code >= 400 else 'INFO')
            detail = {'type': 'HTTP', 'method': method, 'route': safe_route(data.get('route')),
                      'status': code, 'seconds': duration}
        except (ValueError, TypeError, AttributeError):
            return None
    elif match := JAVA.match(message):
        level, _, module, trace = match.groups()
        level = 'DEBUG' if level == 'TRACE' else level
        detail = {'type': 'Java', 'module': module}
        # 只允许应用主动输出的固定诊断代码, 不保存可包含客户数据的自由文本.
        event = re.search(r'\b(CC_[A-Z_]{3,45})\b', message[match.end():])
        if event:
            detail['event'] = event[1]
        elif re.fullmatch(r'\s*-+开始定时任务-+|\s*-+结束定时任务-+', message[match.end():]):
            return None
        if summary := SAFE_JAVA_CAUSE.fullmatch(message[match.end():]):
            if summary[2]:
                detail['cause'] = summary[2]
            if summary[3]:
                detail['providerCode'] = int(summary[3])
            if summary[4] != '-':
                detail['source'] = summary[4]
        elif database := DATABASE.fullmatch(message[match.end():]):
            detail.update(type='数据库', cause=database[1], databaseCode=int(database[3]),
                          sqlState=database[4], category=database[5])
            if database[2] != '-':
                detail['source'] = database[2]
    elif match := STACK.match(message):
        error, frame, source = match.groups()
        level = 'ERROR'
        detail = {'type': '异常', 'exception': error} if error else {
            'type': '堆栈', 'frame': frame, 'source': source}
    elif service == 'maintenance' and (event := re.match(
            r'^CC_MAINT (ERROR|WARN|INFO) ([A-Z_]{2,45}) ([A-Za-z][A-Za-z0-9_]{1,60})(?: line=([0-9]{1,8})(?: mysql=([0-9]{3,5}/[A-Z0-9]{5}))?)?(?: trace=([0-9a-f]{32}))?$', message)):
        level = event[1]
        detail = {'type': '维护', 'event': event[2], 'cause': event[3]}
        if event[4]:
            detail['line'] = int(event[4])
        if event[5]:
            detail['mysqlCode'] = event[5]
        trace = event[6] or ''
    elif service == 'mysql' and (event := re.search(r'\[(ERROR|Warning|System|Note)\] \[(MY-\d{6})\]', message)):
        level = {'ERROR': 'ERROR', 'Warning': 'WARN'}.get(event[1], 'INFO')
        detail = {'type': 'MySQL', 'event': event[2]}
    elif service == 'redis' and re.search(r'\d{2}:\d{2}:\d{2}\.\d+ [#*] ', message):
        detail = {'type': 'Redis', 'event': 'READY' if 'Ready to accept connections' in message else 'SERVER'}
        level = 'WARN' if ' # ' in message else 'INFO'
    elif service == 'nginx' and (event := re.match(r'^\d{4}/\d\d/\d\d \d\d:\d\d:\d\d \[(warn|error|crit|alert|emerg)\]', message)):
        level = 'WARN' if event[1] == 'warn' else 'ERROR'
        detail = {'type': 'Nginx', 'event': 'UPSTREAM' if 'upstream' in message else 'SERVER'}
    return (level, '' if trace == '-' else trace, detail) if detail else None


def trim(db):
    """清理最早记录与过期记录, 让数据库空页复用而不反复重写文件."""
    db.execute('DELETE FROM entry WHERE time < ?', (stamp(timedelta(days=-KEEP_DAYS)),))
    db.execute('DELETE FROM entry WHERE id IN (SELECT id FROM entry ORDER BY time DESC,id DESC LIMIT -1 OFFSET ?)',
               (MAX_ROWS,))


def collect_service(service):
    """按容器ID和增量时间游标采集, 相同日志重读时用稳定指纹去重."""
    if shutil.disk_usage(root()).free < MIN_FREE:
        raise OSError('维护卷可用空间不足')
    metadata = docker_api.inspect(service)
    container = metadata['Id']
    driver = metadata.get('HostConfig', {}).get('LogConfig', {})
    with database() as db:
        previous = db.execute('SELECT container,time FROM cursor WHERE service=?', (service,)).fetchone()
    since = previous['time'] if previous and previous['container'] == container and previous['time'] else stamp(timedelta(hours=-24))
    whole, fraction = since[:-1].split('.')
    seconds = int(datetime.fromisoformat(whole + '+00:00').timestamp())
    query = urlencode({'stdout': 1, 'stderr': 1, 'timestamps': 1,
                       'since': f'{seconds}.{fraction}', 'tail': 1500})
    lines, truncated = docker_api.log_lines(container, query)
    latest = since
    entries = []
    current_trace = ''
    for raw in lines:
        token, _, payload = raw.partition(b' ')
        if not STAMP.fullmatch(token):
            continue
        time_value = token.decode()
        whole, _, fraction = time_value[:-1].partition('.')
        time_value = whole + '.' + fraction.ljust(9, '0') + 'Z'
        latest = max(latest, time_value)
        item = project(service, payload[:4096].decode('utf-8', 'replace'))
        if item:
            level, trace, detail = item
            if detail['type'] == 'Java':
                current_trace = trace
            elif detail['type'] in ('异常', '堆栈'):
                trace = current_trace
            identifier = hashlib.sha256(container.encode() + raw).hexdigest()
            entry_service = service
            if detail['type'] == 'Java' and (client := CLIENT.search(payload[:4096].decode('utf-8', 'replace'))):
                entry_service, kind, route, version, environment, related = client.groups()
                trace = '' if related == '-' else related
                detail = {'type': kind, 'route': route, 'version': version, 'environment': environment}
            entries.append((identifier, entry_service, time_value, level, trace,
                            json.dumps(detail, ensure_ascii=False)))
    with database() as db:
        trim(db)
        db.executemany('INSERT OR IGNORE INTO entry VALUES(?,?,?,?,?,?)', entries)
        trim(db)
        # 日志读到字节上限时保留原游标, 由Docker轮转或后续正常采样恢复.
        state = '采集达到上限，部分日志可能缺失' if truncated or len(lines) >= 1500 else '已采集'
        if state == '已采集' and driver.get('Type') == 'json-file' and not driver.get('Config', {}).get('max-size'):
            state = '已采集，Docker原始日志未配置容量轮转'
        db.execute('INSERT OR REPLACE INTO cursor VALUES(?,?,?,?)',
                   (service, container, since if truncated else latest, state))
        return state


def collect(services=None, report=None):
    """定时或替换前从固定容器收集, 独立记录各服务不可用的原因."""
    result = {}
    for service in services or docker_api.NAMES:
        try:
            # 同一服务的周期采集和升级前采集串行, 避免旧游标覆盖新容器记录.
            with (root() / (service + '.lock')).open('a') as lock:
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
                result[service] = collect_service(service)
        except (OSError, RuntimeError, sqlite3.Error, ValueError, KeyError) as error:
            reason = '私有卷空间不足' if isinstance(error, OSError) and '空间不足' in str(error) else '暂不可采集'
            result[service] = reason
            if shutil.disk_usage(root()).free >= MIN_FREE:
                try:
                    with database() as db:
                        db.execute('INSERT INTO cursor(service,state) VALUES(?,?) '
                                   'ON CONFLICT(service) DO UPDATE SET state=excluded.state', (service, reason))
                except (OSError, sqlite3.Error):
                    pass
            if report:
                report('WARN', 'LOG_COLLECTION', error)
    return result


def record_worker(level, operation, error, line, mysql_code=None):
    """持久化短生命周期工作进程的诊断, 避免容器删除时丢失错误信息."""
    try:
        if shutil.disk_usage(root()).free < MIN_FREE:
            return
        at = stamp()
        detail = {'type': '维护', 'event': operation, 'cause': error, 'line': line}
        if mysql_code:
            detail['mysqlCode'] = mysql_code
        data = json.dumps(detail, ensure_ascii=False)
        key = hashlib.sha256((at + data).encode()).hexdigest()
        with database() as db:
            trim(db)
            db.execute('INSERT OR IGNORE INTO entry VALUES(?,?,?,?,?,?)',
                       (key, 'maintenance', at, level, '', data))
    except (OSError, sqlite3.Error):
        # 维护工作的原始失败及恢复状态以任务持久记录为准.
        return


def query(service=None, hours=24, level=None, keyword='', trace='', page=1, size=100, *, until=None):
    """固定条件和有界分页适用于后台查询及诊断导出."""
    if (service is not None and service not in {*docker_api.NAMES, 'web', 'miniapp'}
            or hours not in (1, 6, 24, MAX_HOURS) or level and level not in LEVELS
            or not isinstance(keyword, str) or len(keyword) > 80
            or trace and not TRACE.fullmatch(trace) or not 1 <= page <= 100):
        raise ValueError('日志查询条件无效')
    start, end = window(hours, until)
    where, params = ['time >= ?', 'time <= ?'], [start, end]
    for key, value in (('service', service), ('level', level), ('trace', trace)):
        if value:
            where.append(key + '=?')
            params.append(value)
    if keyword:
        where.append('instr(lower(detail),lower(?))>0')
        params.append(keyword)
    with database() as db:
        rows = db.execute('SELECT * FROM entry WHERE ' + ' AND '.join(where)
                          + ' ORDER BY time DESC,id DESC LIMIT ? OFFSET ?',
                          (*params, size + 1, (page - 1) * size)).fetchall()
        states = {row['service']: row['state'] for row in db.execute('SELECT service,state FROM cursor')}
    return {'records': [{**dict(row), 'detail': json.loads(row['detail'])} for row in rows[:size]],
            'more': len(rows) > size, 'collection': states, 'from': start, 'through': end}
