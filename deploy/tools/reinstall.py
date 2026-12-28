"""只供本机源码安装入口运行, 在标准维护锁内直接重置测试库."""

import os
from pathlib import Path
import re
import sys

sys.path.insert(0, '/app')
import docker_api
import operation_lock

DEPLOY = Path('/runtime')
STATE = Path('/state')
CONTROL = Path('/control')
PROJECT = 'platform-wxshop'
DATA = ('mysql-data', 'redis-data', 'upload-data')
ORDER = ('nginx', 'platform-api', 'platform-admin', 'maintenance', 'redis', 'mysql')
MARKERS = ('.initialized', '.initializing')
CONFIG = ('secrets/platform-bootstrap.txt', 'secrets/platform-bootstrap.runtime.txt',
          'private/runtime-secrets/platform-bootstrap.runtime.txt', 'private/maintenance/token', '.env')
LABEL = 'com.docker.compose.'


def check(condition, message):
    """无法证明资源安全时拒绝后续操作."""
    if not condition:
        raise ValueError(message)


def lines(*args):
    """读取固定命令的简短输出, 不向终端打印容器环境变量."""
    return docker_api.run(['docker', *args]).decode().splitlines()


def location(path):
    """统一 Docker Desktop 记录的 Windows 路径分隔符和盘符."""
    path = path.replace('\\', '/').rstrip('/')
    return path.casefold() if path[1:3] == ':/' else path


def container_details(cid):
    """按完整容器编号核对身份, 诊断中只展示名称和状态."""
    check(re.fullmatch('[0-9a-f]{64}', cid), '容器编号异常, 请在 Docker Desktop 核对容器列表。')
    try:
        info = docker_api.request('/containers/' + cid + '/json')
    except RuntimeError as error:
        raise ValueError(f'无法读取容器 {cid[:12]}，请等其他任务结束后重试。') from error
    check(info.get('Id') == cid, '容器清单发生变化，请重新打开「一键安装」。')
    return info


def current_installer(info):
    """维护镜像可能带有项目标签, 只识别当前持锁操作启动的临时安装容器."""
    config = info['Config']
    operation = os.environ.get('CARATCRAFT_LOCAL_OPERATION')
    return (bool(operation) and info['Id'][:12] == os.environ.get('HOSTNAME') == config.get('Hostname')
            and info['State'].get('Running') and info['HostConfig'].get('AutoRemove')
            and config.get('Cmd') == ['python', '-B', '/deployment/tools/reinstall.py']
            and 'CARATCRAFT_LOCAL_OPERATION=' + operation in (config.get('Env') or []))


def describe_container(info):
    """提供可在 Docker Desktop 直接找到的容器名, 不输出启动参数或配置."""
    name = info['Name'].lstrip('/')
    state = info['State']['Status']
    return f'{name}（{state}）'


def inventory():
    """限定本目录的六个服务和三只本地卷, 同名或共享资源一律拒绝."""
    check(docker_api.PROJECT == PROJECT, '项目标识异常。')
    containers = {}
    volumes = {}
    names = set(lines('volume', 'ls', '--format', '{{.Name}}'))
    for kind in DATA:
        name = PROJECT + '_' + kind
        if name not in names:
            continue
        info = docker_api.request('/volumes/' + name)
        labels = info.get('Labels') or {}
        check(info['Name'] == name and info['Driver'] == 'local' and not info.get('Options')
              and labels.get(LABEL + 'project') == PROJECT and labels.get(LABEL + 'volume') == kind,
              '不能确认数据卷归属: ' + name)
        volumes[kind] = info
    known = set(lines('ps', '-a', '--format', '{{.Names}}'))
    for service in ORDER:
        if docker_api.NAMES[service] not in known:
            continue
        info = docker_api.inspect(service)
        labels = info['Config']['Labels']
        check(location(labels.get(LABEL + 'project.working_dir', '')) == location(os.environ['INSTALL_DIR']),
              f'容器 {docker_api.NAMES[service]} 来自其他目录，请在原安装目录操作。')
        if service in ('platform-admin', 'platform-api'):
            modes = [entry for entry in (info['Config'].get('Env') or [])
                     if entry.startswith('CARATCRAFT_ENV=')]
            check('CARATCRAFT_ENV=production' not in modes, '正式业务环境禁止重装。')
            if modes or not (DEPLOY / '.env').is_file():
                check(modes in (['CARATCRAFT_ENV=local'], ['CARATCRAFT_ENV=lan']),
                      f'无法确认 {docker_api.NAMES[service]} 属于内测环境，已停止。')
        check(not info['State']['Paused'] and not info['State']['Restarting'], '服务状态不稳定, 请稍后重试。')
        containers[service] = info['Id']
        if service in ('mysql', 'redis'):
            kind = service + '-data'
            destination = '/var/lib/mysql' if service == 'mysql' else '/data'
            check(kind in volumes and any(m.get('Name') == volumes[kind]['Name']
                  and m.get('Destination') == destination for m in info['Mounts']), '数据库挂载不匹配。')
    owned = set(lines('ps', '-aq', '--no-trunc', '--filter', 'label=' + LABEL + 'project=' + PROJECT))
    targets = set(containers.values())
    missing = [docker_api.NAMES[service] for service, cid in containers.items() if cid not in owned]
    check(not missing, '盘点时服务发生变化，请检查后重试：' + '、'.join(missing))
    # 即使是本次安装程序也不能占用业务卷, 只允许核实过的服务引用这些卷.
    for info in volumes.values():
        used = set(lines('ps', '-aq', '--no-trunc', '--filter', 'volume=' + info['Name']))
        if used - targets:
            users = [describe_container(container_details(cid)) for cid in sorted(used - targets)]
            raise ValueError('数据卷 ' + info['Name'] + ' 被其他容器引用：' + '、'.join(users)
                             + '。请核对挂载关系，不能直接删除共享数据卷。')
    conflicts = []
    for cid in sorted(owned - targets):
        info = container_details(cid)
        if not current_installer(info):
            conflicts.append(describe_container(info))
    check(not conflicts, '另有同项目容器：' + '、'.join(conflicts)
          + '。请在 Docker Desktop 核对这些容器的用途，等待其他任务结束后再试。')
    return containers, volumes


def config_files(empty=False):
    """只重置安装程序生成的文件和空标记目录, 保留原有证书、密钥和其他文件."""
    for name in ('secrets', 'private', 'private/runtime-secrets', 'private/maintenance'):
        path = DEPLOY / name
        check(not path.is_symlink() and (not path.exists() or path.is_dir()), '配置目录异常：' + name)
    paths = []
    for name in (*MARKERS, *CONFIG):
        path = DEPLOY / name
        check(not path.is_symlink(), '部署目录存在链接, 不能继续。')
        if not path.exists():
            continue
        if name in MARKERS:
            check(path.is_dir() and not any(path.iterdir()), '安装标记应为空目录：' + name)
        else:
            check(path.is_file(), '配置文件类型异常：' + name)
        paths.append(path)
    record = DEPLOY / 'private/installed.json'
    if record.exists() or record.is_symlink():
        check(empty and record.is_file() and not record.is_symlink(), '签名安装环境请使用平台升级。')
        paths.append(record)
    env = DEPLOY / '.env'
    if env.exists():
        modes = [line.split('=', 1)[1].strip() for line in env.read_text('utf-8-sig').splitlines()
                 if line.startswith('CARATCRAFT_ENV=')]
        check(modes in (['local'], ['lan']), '只有明确标记为本地或局域网的内测环境才能重装。')
    return paths


def confirm(containers, volumes):
    """只对实际存在的业务卷确认一次, 空行继续, 其他输入取消."""
    names = {'mysql-data': '账号和订单数据库', 'upload-data': '上传文件', 'redis-data': '缓存'}
    print('Docker 中仍有以下本项目数据卷：')
    for kind, volume in volumes.items():
        print(f"  {names[kind]}（{volume['Name']}）")
    if 'mysql-data' in volumes:
        counts = ''
        if 'mysql' in containers and docker_api.inspect('mysql')['State']['Running']:
            try:
                counts = docker_api.database('SELECT (SELECT COUNT(*) FROM SYS_USER), '
                                             '(SELECT COUNT(*) FROM mall_user), (SELECT COUNT(*) FROM mall_order);')
            except RuntimeError:
                pass
        values = counts.strip().split()
        if len(values) == 3 and all(v.isdecimal() for v in values):
            print('已有后台账号 {} 个, 顾客 {} 人, 订单 {} 笔。'.format(*values))
        else:
            print('无法读取旧库数量, 不能当作空库。')
    print('继续将永久清空上面列出的数据卷并重置安装配置，无法撤销。')
    return input('按回车清空并重新安装，按 Ctrl+C 取消：') == ''


def verify_lock(identifier):
    """核实持锁进程仍在线且本次操作确实由安装入口发起."""
    with operation_lock.borrow(STATE, identifier):
        check(operation_lock.read_record(STATE)['action'] == 'install', '安装授权已失效。')
    check(not (CONTROL / 'maintenance').exists(), '升级或恢复期间不能重装。')


def install(identifier):
    """确认后停写并复核, 仅重置已核对的测试环境."""
    verify_lock(identifier)
    containers, volumes = inventory()
    empty = os.environ.get('CARATCRAFT_EMPTY_INSTALL') == '1'
    check(not empty or not (containers or volumes), '安装期间发现新的项目资源，已停止。')
    paths = config_files(empty)
    # 已通过归属和配置检查的首次安装只允许续装, 不进入清空分支.
    if DEPLOY / '.initializing' in paths and DEPLOY / '.initialized' not in paths:
        check(DEPLOY / '.env' in paths, '上次安装的配置缺失，已保留数据，请恢复原配置。')
        check(set(DATA[:2]).issubset(volumes) or not (containers or volumes),
              '上次安装的数据卷不完整，已保留数据，请检查安装记录。')
        print('上次安装尚未完成，正在继续，保留原有数据和密码。')
        return 3 if volumes else 4
    # Git 不同步本机配置. 全新安装在重置后生成新凭据, 不用旧配置连接数据库.
    if volumes and not confirm(containers, volumes):
        print('已取消, 未重置任何数据。')
        return 2
    verify_lock(identifier)
    check((containers, volumes) == inventory() and paths == config_files(empty), '环境已发生变化, 请重新检查。')
    marker = CONTROL / 'source-maintenance'
    check(not marker.is_symlink(), '停写标记异常。')
    previous = marker.read_bytes() if marker.exists() else None
    stopped = []
    try:
        marker.write_text(identifier)
        marker.chmod(0o644)
        if not (containers or volumes or paths):
            return 0
        for service, cid in containers.items():
            if docker_api.inspect(service)['State']['Running']:
                print('正在停止 ' + service + ' ...')
                docker_api.run(['docker', 'stop', '--time', '120', cid])
                stopped.append(cid)
        verify_lock(identifier)
        check((containers, volumes) == inventory() and paths == config_files(empty), '停止服务后资源发生变化。')
        for service in containers:
            check(not docker_api.inspect(service)['State']['Running'], '服务重新启动, 已取消。')
    except BaseException:
        for cid in reversed(stopped):
            docker_api.run(['docker', 'start', cid])
        if previous is None:
            marker.unlink(missing_ok=True)
        else:
            marker.write_bytes(previous)
        raise
    print('正在重置本机内测环境，不生成备份 ...')
    for cid in containers.values():
        verify_lock(identifier)
        docker_api.run(['docker', 'rm', cid])
    for kind in DATA:
        if kind in volumes:
            verify_lock(identifier)
            info = volumes[kind]
            check(docker_api.request('/volumes/' + info['Name']) == info, '卷已变更, 停止重装。')
            docker_api.run(['docker', 'volume', 'rm', info['Name']])
    verify_lock(identifier)
    check(paths == config_files(empty), '安装配置已变化，停止重装。')
    for path in paths:
        if path.name in MARKERS:
            path.rmdir()
        else:
            path.unlink()
    return 0


if __name__ == '__main__':
    os.umask(0o077)
    try:
        sys.exit(install(os.environ['CARATCRAFT_LOCAL_OPERATION']))
    except (Exception, KeyboardInterrupt) as error:
        print('全新安装未完成。' + (str(error) if isinstance(error, (ValueError, RuntimeError))
                          else '请检查 Docker 和部署目录权限。'), file=sys.stderr)
        sys.exit(1)
