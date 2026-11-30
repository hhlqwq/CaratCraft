"""读取单个任务的安全进度, 不提供任何维护操作."""

import hashlib
import hmac
import json
import re
import time
import uuid

import upgrades

LIFETIME = 4 * 60 * 60
TOKEN_PATTERN = re.compile(r'([0-9a-f-]{36})\.([0-9]{10})\.([0-9a-f]{64})')


def signature(key, claim):
    """复用持久部署密钥进行域隔离签名, 浏览器只取得该声明的摘要."""
    return hmac.digest(key, ('caratcraft:upgrade-progress:read:v1:' + claim).encode(), hashlib.sha256).hex()


def issue(key, identifier=None):
    """为现有任务或下一次上传签发四小时只读凭证."""
    if identifier is None:
        identifier = str(uuid.uuid4())
    else:
        upgrades.load_job(identifier)
    claim = identifier + '.' + str(int(time.time()) + LIFETIME)
    return {'id': identifier, 'ticket': claim + '.' + signature(key, claim), 'maxAge': LIFETIME}


def read(key, ticket):
    """验证权限范围、期限及任务标识, 重启后仍可用原密钥验证."""
    match = TOKEN_PATTERN.fullmatch(ticket)
    if not match:
        raise PermissionError('升级进度凭证缺失或无效')
    identifier, expires, mac = match.groups()
    now = int(time.time())
    if not now < int(expires) <= now + LIFETIME or not hmac.compare_digest(
            mac, signature(key, identifier + '.' + expires)):
        raise PermissionError('升级进度凭证已失效')
    job_path = upgrades.job_path(identifier)
    if job_path.is_file():
        job = upgrades.load_job(identifier)
        marker = upgrades.CONTROL / 'maintenance'
        job['recoveryRequired'] = (job.get('status') == 'FAILED' and marker.is_file()
                                   and marker.read_text() == identifier)
    else:
        path = validation_path(identifier)
        if not path.is_file():
            return {'id': identifier, 'status': 'WAITING', 'events': []}
        job = json.loads(path.read_text())
    return {field: job[field] for field in
            ('id', 'version', 'status', 'stage', 'createdAt', 'updatedAt', 'events', 'work', 'warnings', 'recoveryRequired')
            if field in job}


def validation_path(identifier):
    """校验记录独立于安装任务, 失败上传不会占用恢复流程."""
    upgrades.job_path(identifier)
    return upgrades.STATE / 'validation' / (identifier + '.json')


class Validation:
    """阶段变化立即落盘, 大文件校验计数限频写入."""

    def __init__(self, identifier):
        """初始化只包含安全进度的记录."""
        self.path = validation_path(identifier)
        self.data = {'id': identifier, 'createdAt': upgrades.timestamp(), 'events': []}
        self.last = 0
        self.path.parent.mkdir(parents=True, exist_ok=True)
        if self.path.exists() or upgrades.job_path(identifier).exists():
            raise ValueError("该上传任务已经使用, 请重新选择文件")

    def report(self, stage, completed=None, total=None, status='VALIDATING', message=None):
        """持久化阶段变化及已实际处理的字节."""
        changed = stage != self.data.get('stage') or status != self.data.get('status')
        if not changed and time.monotonic() - self.last < 1 and completed != total:
            return
        now = upgrades.timestamp()
        if changed:
            self.data['events'].append({'time': now, 'stage': stage, 'status': status,
                                        'message': message or stage})
        self.data.update(stage=stage, status=status, updatedAt=now)
        self.data.pop('work', None)
        if total:
            self.data['work'] = {'completed': completed, 'total': total, 'unit': 'bytes'}
        upgrades.atomic(self.path, self.data)
        self.last = time.monotonic()

    def stop(self, message):
        """保留失败时的实际阶段及安全原因."""
        self.report(self.data.get('stage', 'CHECK_FORMAT'), status='VALIDATION_FAILED', message=message)


def cleanup():
    """只清理到期的校验进度文件, 保留升级任务及恢复备份."""
    deadline = time.time() - LIFETIME
    for path in (upgrades.STATE / 'validation').glob('*.json'):
        if path.stat().st_mtime < deadline:
            path.unlink(missing_ok=True)
