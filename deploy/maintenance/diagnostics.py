"""以固定、安全投影生产短期诊断包, 不复制原始日志及配置."""

from datetime import datetime, timedelta, timezone
import fcntl
from concurrent.futures import ThreadPoolExecutor
import json
import re
import shutil
import sqlite3
import traceback
import uuid
import zipfile

import docker_api
import metrics
import runtime_logs
import upgrades

TTL = timedelta(minutes=30)
MAX_BYTES = 8 * 1024**2


def report(level, operation, error, persist=False, trace=""):
    """记录故障阶段和异常类型, 原始命令、参数及错误文本不进入日志."""
    frames = traceback.extract_tb(error.__traceback__)
    location = str(frames[-1].lineno) if frames else '0'
    code = re.search(r'MySQL=([0-9]{3,5}/[A-Z0-9]{5})', str(error))
    trace_field = ' trace=' + trace if runtime_logs.TRACE.fullmatch(trace) else ''
    print(f'CC_MAINT {level} {operation} {type(error).__name__} line={location}'
          + (' mysql=' + code[1] if code else '') + trace_field, flush=True)
    if persist:
        runtime_logs.record_worker(level, operation, type(error).__name__, int(location), code[1] if code else None)


def folder():
    """与Nginx公开目录隔离的维护卷私有存储."""
    path = runtime_logs.root() / 'exports'
    path.mkdir(mode=0o700, exist_ok=True)
    return path


def cleanup():
    """清理到期诊断文件及中断遗留, 仅处理本模块生成的规范名称."""
    now = datetime.now(timezone.utc)
    for path in folder().iterdir():
        if re.fullmatch(r'[0-9a-f-]{36}\.(zip|tmp)', path.name):
            if datetime.fromtimestamp(path.stat().st_mtime, timezone.utc) + TTL <= now:
                path.unlink(missing_ok=True)


def snapshot():
    """只选取运行资源、白名单容器身份及真实健康状态."""
    release = upgrades.current_release()
    sample = metrics.current()
    host = sample.get('host', {})
    resources = {key: host[key] for key in ('origin', 'architecture', 'cores', 'cpuPercent',
                 'memoryTotal', 'memoryPercent', 'storage') if key in host}
    resources['networks'] = [{k: v for k, v in item.items() if k in (
        'name', 'receivedBytes', 'sentBytes', 'receiveBytesPerSecond', 'sendBytesPerSecond')}
        for item in host.get('networks', [])[:30]]
    with ThreadPoolExecutor(max_workers=6) as workers:
        services = list(workers.map(service_status, docker_api.NAMES))
    environment = next((item['environment'] for item in services if 'environment' in item), '未获取')
    jobs = [{key: item.get(key) for key in ('version', 'status', 'stage', 'createdAt', 'updatedAt')}
            for item in upgrades.jobs()]
    archive = {}
    try:
        archive_file = upgrades.STATE / 'logs' / 'status.json'
        value = json.loads(archive_file.read_text())
        archive = {key: value.get(key) for key in ('status', 'scheduledDate', 'startedAt',
                   'finishedAt', 'deletedRecords', 'expiredArchives')}
    except (OSError, ValueError):
        archive = {'status': '不可获取'}
    return {'release': {key: release.get(key) for key in ('version', 'builtAt', 'installedAt', 'updatedAt')},
            'environment': environment, 'resources': resources, 'services': services, 'tasks': jobs, 'archive': archive}


def service_status(name):
    """投影实际连接探针退出状态, 丢弃命令及标准输出."""
    try:
        data = docker_api.inspect(name)
        state = data['State']
        config = data['Config']
        health = state.get('Health', {})
        probes = health.get('Log') or []
        result = {'service': name, 'status': state['Status'],
                  'health': health.get('Status', '未配置'), 'startedAt': state['StartedAt'],
                  'imageId': data['Image'],
                  'build': config.get('Labels', {}).get('org.opencontainers.image.revision'),
                  'logDriver': data['HostConfig']['LogConfig']['Type']}
        if probes:
            result['lastProbe'] = {key: probes[-1].get(key) for key in ('Start', 'End', 'ExitCode')}
        if name == 'platform-admin':
            result['environment'] = next((value.removeprefix('CARATCRAFT_ENV=') for value in config.get('Env', [])
                                          if value in ('CARATCRAFT_ENV=local', 'CARATCRAFT_ENV=lan',
                                                       'CARATCRAFT_ENV=production')), '未获取')
        return result
    except (OSError, RuntimeError, KeyError, ValueError) as error:
        return {'service': name, 'status': '不可采集', 'reason': type(error).__name__}


def create(hours):
    """单并发生成固定ZIP, 故障分项标识, 限制保留数量和单包大小."""
    if hours not in (1, 6, 24, runtime_logs.MAX_HOURS):
        raise ValueError('诊断时间范围无效')
    with (folder() / 'export.lock').open('a') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError as error:
            raise ValueError('已有诊断任务正在执行, 请稍后重试') from error
        cleanup()
        if len(list(folder().glob('*.zip'))) >= 3:
            raise ValueError('诊断包暂存已满, 请等待已有文件到期')
        if shutil.disk_usage(folder()).free < runtime_logs.MIN_FREE + MAX_BYTES:
            raise ValueError('私有维护卷空间不足')
        identifier = str(uuid.uuid4())
        temporary = folder() / (identifier + '.tmp')
        destination = folder() / (identifier + '.zip')
        files = {'system.json': snapshot()}
        for service in (*docker_api.NAMES, 'web', 'miniapp'):
            try:
                files[f'logs/{service}.json'] = runtime_logs.query(service, hours, size=500)
            except (OSError, RuntimeError, ValueError, sqlite3.Error) as error:
                files[f'logs/{service}.json'] = {'status': '不可采集', 'reason': type(error).__name__}
        files['manifest.json'] = {'createdAt': upgrades.timestamp(), 'hours': hours,
                                  'files': sorted([*files, 'manifest.json'])}
        try:
            with zipfile.ZipFile(temporary, 'x', compression=zipfile.ZIP_DEFLATED) as archive:
                for name, data in files.items():
                    archive.writestr(name, json.dumps(data, ensure_ascii=False))
            if temporary.stat().st_size > MAX_BYTES:
                raise ValueError('诊断包超过容量上限')
            temporary.rename(destination)
        finally:
            temporary.unlink(missing_ok=True)
        return {'id': identifier, 'bytes': destination.stat().st_size, 'expiresIn': int(TTL.total_seconds())}


def download(identifier):
    """允许读取未到期的规范UUID文件, 返回已打开的私有流."""
    if str(uuid.UUID(identifier)) != identifier:
        raise ValueError('诊断包标识无效')
    path = folder() / (identifier + '.zip')
    if (not path.is_file() or path.is_symlink()
            or datetime.fromtimestamp(path.stat().st_mtime, timezone.utc) + TTL <= datetime.now(timezone.utc)):
        raise ValueError('诊断包不存在或已过期')
    return path.open('rb'), path.stat().st_size
