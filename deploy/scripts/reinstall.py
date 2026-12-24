"""只供本机源码安装菜单运行, 在标准维护锁内备份并重置测试库."""

import hashlib
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
import tarfile
from datetime import datetime, timezone

sys.path.insert(0, '/app')
import docker_api
import operation_lock

DEPLOY = Path('/deployment')
STATE = Path('/state')
CONTROL = Path('/control')
PROJECT = 'platform-wxshop'
DATA = ('mysql-data', 'redis-data', 'upload-data')
ORDER = ('nginx', 'platform-api', 'platform-admin', 'maintenance', 'redis', 'mysql')
CONFIG = ('.env', '.initialized', '.initializing', 'private', 'secrets/platform-bootstrap.txt',
          'secrets/platform-bootstrap.runtime.txt')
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
    check(info.get('Id') == cid, '容器清单发生变化，请重新打开「构建与安装」。')
    return info


def current_installer(info):
    """维护镜像可能带有项目标签, 只识别当前持锁操作启动的临时安装容器."""
    config = info['Config']
    operation = os.environ.get('CARATCRAFT_LOCAL_OPERATION')
    return (bool(operation) and info['Id'][:12] == os.environ.get('HOSTNAME') == config.get('Hostname')
            and info['State'].get('Running') and info['HostConfig'].get('AutoRemove')
            and config.get('Cmd') == ['python', '-B', '/deployment/scripts/reinstall.py']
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
            check('CARATCRAFT_ENV=production' not in info['Config']['Env'], '正式业务环境禁止重装。')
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


def config_files():
    """只备份部署目录中的私有配置, 拒绝符号链接和特殊文件."""
    for name in ('secrets', 'backups', *CONFIG):
        path = DEPLOY / name
        check(not path.is_symlink(), '部署目录存在链接, 不能继续。')
    check(not (DEPLOY / 'private/installed.json').exists(), '签名安装环境请使用平台升级。')
    env = DEPLOY / '.env'
    if env.exists():
        modes = [line.split('=', 1)[1].strip() for line in env.read_text('utf-8-sig').splitlines()
                 if line.startswith('CARATCRAFT_ENV=')]
        check(modes in (['local'], ['lan']), '只有明确标记为本地或局域网的内测环境才能重装。')
    paths = [DEPLOY / name for name in CONFIG if (DEPLOY / name).exists()]
    for path in paths:
        for item in [path, *path.rglob('*')]:
            check(not item.is_symlink() and (item.is_file() or item.is_dir()), '私有文件类型异常。')
    return paths


def confirm(containers, volumes, paths):
    """展示旧数据及预期范围, 必须由操作者在终端输入本次确认码."""
    print('\n全新安装  ·  ' + os.environ['INSTALL_DIR'])
    print('将重建的服务: ' + ('、'.join(containers) or '无旧服务'))
    print('将重置的数据卷: ' + ('、'.join(v['Name'] for k, v in volumes.items() if k != 'upload-data') or '无'))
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
    if paths or containers or volumes:
        print('将停止上述服务并备份旧数据和配置至 deploy/backups。新库不会继承旧账号、订单和设置。')
    print('保留上传卷、已有备份、镜像和其他项目。日常更新请取消并选 1。')
    code = str(secrets.randbelow(9000) + 1000)
    return input(f'确认全新安装请输入 {code}, 直接回车取消: ').strip() == code


def checksum(path):
    """落盘后重新读取文件, 生成恢复校验值."""
    with path.open('rb') as stream:
        os.fsync(stream.fileno())
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def save_volume(info, folder, image):
    """停机后通过只读挂载生成物理备份, 再逐文件与原卷比对."""
    target = folder / (info['Name'] + '.tar')
    command = ['docker', 'run', '--rm', '--network', 'none', '--read-only', '--pull', 'never',
               '--mount', 'type=volume,source=' + info['Name'] + ',target=/source,readonly,volume-nocopy']
    with target.open('xb') as output:
        docker_api.run(command + [image, 'tar', '-C', '/source', '-cf', '-', '.'], output=output, timeout=3600)
    with target.open('rb') as archive:
        subprocess.run(command + ['-i', image, 'tar', '-C', '/source', '-df', '-'], stdin=archive,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=3600, check=True)
    return target


def backup(folder, volumes, paths, image):
    """校验所有备份后才写完成清单, 任一失败均不得移除容器或卷."""
    hashes = {}
    for info in volumes.values():
        print('正在备份并校验 ' + info['Name'] + ' ...')
        target = save_volume(info, folder, image)
        hashes[target.name] = checksum(target)
    target = folder / 'settings.tar'
    with tarfile.open(target, 'x') as tar:
        for path in paths:
            tar.add(path, arcname=str(path.relative_to(DEPLOY)))
        if (STATE / 'installed.json').exists():
            tar.add(STATE / 'installed.json', arcname='installed.json')
    with tarfile.open(target) as tar:
        for member in tar:
            if member.isfile():
                source = STATE / member.name if member.name == 'installed.json' else DEPLOY / member.name
                with tar.extractfile(member) as stream, source.open('rb') as original:
                    check(hashlib.file_digest(stream, 'sha256').digest() ==
                          hashlib.file_digest(original, 'sha256').digest(), '配置备份比对失败。')
    hashes[target.name] = checksum(target)
    with (folder / 'SHA256SUMS').open('x') as output:
        for name, value in hashes.items():
            output.write(f'{value}  {name}\n')
        output.flush()
        os.fsync(output.fileno())


def verify_lock(identifier):
    """核实持锁进程仍在线且本次操作确实由安装入口发起."""
    with operation_lock.borrow(STATE, identifier):
        check(operation_lock.read_record(STATE)['action'] == 'install', '安装授权已失效。')
    check(not (CONTROL / 'maintenance').exists(), '升级或恢复期间不能重装。')


def install(identifier):
    """确认后停写并冷备, 仅移除盘点过的容器和数据库、缓存卷."""
    verify_lock(identifier)
    paths = config_files()
    containers, volumes = inventory()
    check(not (containers or volumes) or (DEPLOY / '.env').is_file(),
          '已有数据但缺少原目录配置, 请恢复原配置后再操作。')
    if not confirm(containers, volumes, paths):
        print('已取消, 未重置任何数据。')
        return 2
    verify_lock(identifier)
    check((containers, volumes) == inventory() and paths == config_files(), '环境已发生变化, 请重新检查。')
    marker = CONTROL / 'source-maintenance'
    check(not marker.is_symlink(), '停写标记异常。')
    previous = marker.read_bytes() if marker.exists() else None
    stopped = []
    try:
        marker.write_text(identifier)
        marker.chmod(0o644)
        if not (containers or volumes or paths):
            return 0
        root = DEPLOY / 'backups'
        root.mkdir(mode=0o700, exist_ok=True)
        folder = root / ('reinstall-' + datetime.now(timezone.utc).strftime('%Y%m%d-%H%M%S') + '-' + identifier[:8])
        folder.mkdir(mode=0o700)
        for service, cid in containers.items():
            if docker_api.inspect(service)['State']['Running']:
                print('正在停止 ' + service + ' ...')
                docker_api.run(['docker', 'stop', '--time', '120', cid])
                stopped.append(cid)
        check((containers, volumes) == inventory(), '停止服务后资源发生变化。')
        image = docker_api.request('/containers/' + os.environ['HOSTNAME'] + '/json')['Image']
        backup(folder, volumes, paths, image)
        verify_lock(identifier)
        check((containers, volumes) == inventory() and paths == config_files(), '备份期间资源发生变化。')
        for service in containers:
            check(not docker_api.inspect(service)['State']['Running'], '服务重新启动, 已取消。')
        print('备份校验完成, 请妥善保管 deploy/backups/' + folder.name)
    except BaseException:
        for cid in reversed(stopped):
            docker_api.run(['docker', 'start', cid])
        if previous is None:
            marker.unlink(missing_ok=True)
        else:
            marker.write_bytes(previous)
        raise
    for cid in containers.values():
        verify_lock(identifier)
        docker_api.run(['docker', 'rm', cid])
    for kind in ('mysql-data', 'redis-data'):
        if kind in volumes:
            verify_lock(identifier)
            info = volumes[kind]
            check(docker_api.request('/volumes/' + info['Name']) == info, '卷已变更, 停止重装。')
            docker_api.run(['docker', 'volume', 'rm', info['Name']])
    verify_lock(identifier)
    for path in paths:
        destination = folder / 'previous' / path.relative_to(DEPLOY)
        destination.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        path.rename(destination)
    return 0


if __name__ == '__main__':
    os.umask(0o077)
    try:
        sys.exit(install(os.environ['CARATCRAFT_LOCAL_OPERATION']))
    except (Exception, KeyboardInterrupt) as error:
        print('全新安装未完成。' + (str(error) if isinstance(error, (ValueError, RuntimeError))
                          else '请检查 Docker、备份磁盘空间及目录权限。'), file=sys.stderr)
        sys.exit(1)
