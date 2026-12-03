"""在维护服务就绪前准备应用只读挂载所需的独立根密钥."""

import base64
import fcntl
import hashlib
import os
from pathlib import Path
import re
import secrets
import stat

import docker_api

KEY_NAME = 'service-settings.key'
APPLICATION_UID = 999


def has_encrypted_settings():
    """区分首次部署和密钥丢失, 数据库不可读时禁止生成."""
    result = docker_api.database("""
SET @cc_service_key_probe = IF(EXISTS(SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_SERVICE_SETTING'),
    'SELECT EXISTS(SELECT 1 FROM CC_SERVICE_SETTING WHERE draft IS NOT NULL OR active IS NOT NULL OR previous IS NOT NULL)',
    'SELECT 0');
PREPARE cc_service_key_stmt FROM @cc_service_key_probe;
EXECUTE cc_service_key_stmt;
DEALLOCATE PREPARE cc_service_key_stmt;
""").strip()
    if result not in ('0', '1'):
        raise ValueError('无法确认服务配置密文状态, 请检查数据库后重试')
    return result == '1'


def private_directory(path):
    """只使用现有部署中的普通目录, 不跟随链接."""
    path.mkdir(mode=0o700, exist_ok=True)
    if not stat.S_ISDIR(path.lstat().st_mode):
        raise ValueError('服务配置私有目录不能使用链接或普通文件')


def read_private(path):
    """读取小型私有文件, 不将字节或文件路径写入诊断."""
    try:
        metadata = path.lstat()
    except FileNotFoundError:
        return None
    if not stat.S_ISREG(metadata.st_mode) or metadata.st_size > 120:
        raise ValueError('服务配置密钥及登记必须为独立的普通文件')
    with os.fdopen(os.open(path, os.O_RDONLY | os.O_NOFOLLOW), 'rb') as source:
        return source.read(121).strip()


def create_private(path, content, uid=0):
    """只以排他方式建立新文件, 保护所有已有副本."""
    descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600)
    with os.fdopen(descriptor, 'wb') as output:
        os.fchown(output.fileno(), uid, uid)
        output.write(content)
        output.flush()
        os.fsync(output.fileno())


def prepare_locked(folder, runtime):
    """核对旧版登记、源文件及运行副本, 安全补齐缺失的副本."""
    source = folder / KEY_NAME
    marker = folder / (KEY_NAME + '.created')
    target = runtime / KEY_NAME
    key = read_private(source)
    recorded = read_private(marker)
    running = read_private(target)
    if key is None:
        if recorded is not None or running is not None or has_encrypted_settings():
            raise ValueError('服务配置加密根密钥丢失, 请从独立备份恢复原密钥')
        key = base64.b64encode(secrets.token_bytes(32))
        create_private(source, key)
    if not re.fullmatch(rb'[A-Za-z0-9+/]{43}=', key) or base64.b64encode(base64.b64decode(key)) != key:
        raise ValueError('服务配置加密根密钥格式异常')
    fingerprint = hashlib.sha256(key).hexdigest().encode('ascii')
    if recorded not in (None, b'created', fingerprint):
        raise ValueError('服务配置根密钥与创建登记不一致, 请恢复原密钥')
    if running is not None and running != key:
        raise ValueError('服务配置运行密钥与私有源密钥不一致, 请核对后恢复')
    if recorded is None:
        create_private(marker, fingerprint + b'\n')
    if running is None:
        create_private(target, key, APPLICATION_UID)
    source.chmod(0o600)
    marker.chmod(0o600)
    os.chown(target, APPLICATION_UID, APPLICATION_UID)
    target.chmod(0o600)
    os.chown(runtime, APPLICATION_UID, APPLICATION_UID)
    runtime.chmod(0o700)


def prepare(deployment=Path('/deployment')):
    """供源码启动和旧镜像发起的离线升级共用, 避免等待旧升级进程的任务锁."""
    folder = deployment / 'private'
    runtime = folder / 'runtime-secrets'
    private_directory(folder)
    private_directory(runtime)
    descriptor = os.open(folder / '.service-settings-key.lock',
                         os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW, 0o600)
    with os.fdopen(descriptor, 'rb') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        prepare_locked(folder, runtime)
