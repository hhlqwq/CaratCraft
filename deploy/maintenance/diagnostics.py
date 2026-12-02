"""以固定、安全投影生产短期诊断包, 不复制原始日志及配置."""

from datetime import datetime, timedelta, timezone
import fcntl
from concurrent.futures import ThreadPoolExecutor
from collections import Counter
from html import escape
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
SERVICE_NAMES = {
    'mysql': '业务数据库', 'redis': '缓存服务', 'platform-admin': '管理后台服务',
    'platform-api': '小程序接口服务', 'nginx': '网站代理', 'maintenance': '系统维护服务',
    'web': '后台客户端', 'miniapp': '小程序客户端',
}
DISPLAY_STATES = {
    'local': '本地开发', 'lan': '局域网验收', 'production': '生产环境',
    'running': '运行中', 'exited': '已退出', 'created': '待启动', 'healthy': '健康',
    'unhealthy': '异常', 'starting': '检查中', 'UNAVAILABLE': '不可采集',
    'WAITING': '等待上传', 'VALIDATED': '校验通过', 'QUEUED': '等待执行',
    'RUNNING': '执行中', 'SUCCEEDED': '升级成功', 'FAILED_RECOVERED': '失败后已恢复',
    'FAILED': '执行失败', 'RESTORED': '恢复成功', 'MIGRATING': '数据库增量迁移',
    'BACKING_UP': '备份数据库', 'LOADING_IMAGES': '加载镜像', 'VERIFYING': '检查服务健康',
}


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
    resources = {key: host[key] for key in ('origin', 'originLabel', 'architecture', 'cores', 'cpuPercent',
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
                  'version': metrics.software_version(name, config),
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
        until = datetime.now(timezone.utc)
        start, end = runtime_logs.window(hours, until)
        temporary = folder() / (identifier + '.tmp')
        destination = folder() / (identifier + '.zip')
        files = {'system.json': snapshot()}
        entries = []
        for service in (*docker_api.NAMES, 'web', 'miniapp'):
            try:
                logs = runtime_logs.query(service, hours, size=500, until=until)
                rows = logs['records']
                path = f'logs/{service}.json' if rows else None
                if path:
                    files[path] = rows
                entries.append(log_summary(service, logs, path))
            except (OSError, RuntimeError, ValueError, sqlite3.Error) as error:
                entries.append({'service': service, 'state': '不可采集', 'reason': type(error).__name__,
                                'records': 0, 'truncated': False, 'duplicateErrors': 0, 'file': None})
        files['manifest.json'] = {'createdAt': upgrades.timestamp(), 'hours': hours,
                                  'from': start, 'through': end,
                                  'files': sorted([*files, 'manifest.json', 'report.html']),
                                  'logCoverage': entries}
        try:
            with zipfile.ZipFile(temporary, 'x', compression=zipfile.ZIP_DEFLATED) as archive:
                for name, data in files.items():
                    archive.writestr(name, json.dumps(data, ensure_ascii=False, indent=2))
                archive.writestr('report.html', html_report(files['system.json'], files['manifest.json']))
            if temporary.stat().st_size > MAX_BYTES:
                raise ValueError('诊断包超过容量上限')
            temporary.rename(destination)
        finally:
            temporary.unlink(missing_ok=True)
        return {'id': identifier, 'bytes': destination.stat().st_size, 'expiresIn': int(TTL.total_seconds()),
                'hours': hours, 'from': start, 'through': end}


def log_summary(service, logs, path):
    """按已导出的真实样本计算重复异常和截断, 缺失与空文件分别说明."""
    rows = logs['records']
    distinct = Counter(
        (record['level'], json.dumps(record['detail'], sort_keys=True, ensure_ascii=False))
        for record in rows if record['level'] in ('WARN', 'ERROR')
    )
    collected = logs.get('collection', {}).get(service)
    state = collected or ('已接收客户端事件' if rows and service in ('web', 'miniapp') else '无可导出样本')
    return {
        'service': service, 'records': len(rows), 'state': state,
        'truncated': bool(logs.get('more') or '截断' in state),
        'duplicateErrors': sum(max(0, count - 1) for count in distinct.values()), 'file': path,
        'firstRecordAt': rows[-1].get('time') if rows else None,
        'lastRecordAt': rows[0].get('time') if rows else None,
    }


def html_table(headers, rows):
    """纯文本单元格统一转义, 离线报告不执行脚本也不加载外部资源."""
    header = ''.join(f'<th scope="col">{escape(item)}</th>' for item in headers)
    body = ''.join('<tr>' + ''.join(f'<td>{escape(str(value if value is not None else "未获取"))}</td>'
                                   for value in row) + '</tr>' for row in rows)
    return f'<table><thead><tr>{header}</tr></thead><tbody>{body}</tbody></table>'


def html_report(system, manifest):
    """解释实际记录来源、采集窗口、缺失与重复范围, 不写入原始日志和环境变量."""
    release = system.get('release', {})
    resources = system.get('resources', {})
    overview = html_table(('软件版本', '部署环境', '资源来源', 'CPU', '内存'),
                          [(release.get('version'), display_state(system.get('environment')),
                            resources.get('originLabel') or resources.get('origin'),
                            resources.get('cpuPercent'), resources.get('memoryPercent'))])
    services = html_table(('服务', '运行状态', '健康', '软件版本', '最近启动时间'), [
        (SERVICE_NAMES.get(row.get('service'), '未知服务'), display_state(row.get('status')), display_state(row.get('health')),
         row.get('version'), row.get('startedAt')) for row in system.get('services', [])
    ])
    coverage = html_table(('数据来源', '采集情况', '首条与末条时间', '日志条数', '存在截断', '重复异常', '记录文件'), [
        (SERVICE_NAMES[row['service']], row['state'],
         (str(row['firstRecordAt']) + ' 至 ' + str(row['lastRecordAt'])) if row.get('firstRecordAt') else '无样本',
         row['records'], '是' if row['truncated'] else '否',
         row['duplicateErrors'], row['file'] or '无可导出记录') for row in manifest['logCoverage']
    ])
    tasks = html_table(('目标版本', '状态', '实际阶段', '最近更新时间'), [
        (row.get('version'), display_state(row.get('status')), display_state(row.get('stage')), row.get('updatedAt'))
        for row in system.get('tasks', [])
    ])
    return f'''<!doctype html>
<html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>CaratCraft 离线诊断报告</title>
<style>
body{{font:15px/1.65 system-ui,sans-serif;background:#f5f7f5;color:#243a2f;margin:0}}
main{{max-width:1040px;margin:30px auto;padding:26px;background:#fff;border:1px solid #dbe5df}}
h1{{font-size:28px;margin:0 0 8px}}h2{{font-size:19px;margin-top:26px}}
table{{border-collapse:collapse;width:100%}}th,td{{padding:8px 12px;border-bottom:1px solid #dde6df;text-align:left}}
th{{background:#edf3ee}}.note{{color:#526459}}section{{overflow:auto}}
</style>
<main>
<h1>CaratCraft 离线诊断报告</h1>
<p class="note">生成时间 {escape(str(manifest['createdAt']))} · 最近 {manifest['hours']} 小时</p>
<p class="note">日志查询窗口 {escape(str(manifest.get('from', '待采集')))} 至 {escape(str(manifest.get('through', '待采集')))}（UTC）。</p>
<section><h2>环境与资源</h2>{overview}</section>
<section><h2>实际服务状态</h2>{services}</section>
<section><h2>采集范围和缺失</h2>{coverage}</section>
<p class="note">每个来源最多导出最近 500 条脱敏记录。截断或无样本可能由保留期限、日志轮转或采集状态导致。
重复异常按本包可见的告警及错误摘要归组，首条之外计为重复。仅统计已捕获的记录。</p>
<section><h2>维护任务</h2>{tasks}</section>
</main></html>'''


def display_state(value):
    """把已知的运行与任务状态翻译成中文, 保留尚未知晓的实际状态."""
    return DISPLAY_STATES.get(value, value)


def download(identifier):
    """允许读取未到期的规范UUID文件, 返回已打开的私有流."""
    if str(uuid.UUID(identifier)) != identifier:
        raise ValueError('诊断包标识无效')
    path = folder() / (identifier + '.zip')
    if (not path.is_file() or path.is_symlink()
            or datetime.fromtimestamp(path.stat().st_mtime, timezone.utc) + TTL <= datetime.now(timezone.utc)):
        raise ValueError('诊断包不存在或已过期')
    return path.open('rb'), path.stat().st_size
