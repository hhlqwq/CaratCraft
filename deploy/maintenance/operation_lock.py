"""为标准入口及维护任务提供同一持久卷上的进程锁, 不依赖宿主文件锁工具."""

from contextlib import contextmanager
from contextvars import ContextVar
from datetime import datetime, timezone
import fcntl
import json
import os
from pathlib import Path
import sys
import uuid

BORROWED = ContextVar('local_operation', default=None)


def read_record(state):
    """读取标准入口的持锁记录, 不根据客户端参数选择路径."""
    path = state / 'local-operation.json'
    return json.loads(path.read_text()) if path.exists() else None


def write_record(path, record):
    """原子持久化锁的职责和结果, 不保存环境配置或凭据."""
    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    temporary = path.with_suffix('.tmp')
    with open(temporary, 'w') as output:
        json.dump(record, output)
        output.flush()
        os.fsync(output.fileno())
    temporary.replace(path)
    directory = os.open(path.parent, os.O_RDONLY)
    try:
        os.fsync(directory)
    finally:
        os.close(directory)


@contextmanager
def locked(state, blocking=False):
    """所有写维护操作共用task.lock, 只有标准入口内部命令可借用已持有的锁."""
    if BORROWED.get():
        record = read_record(state)
        if not record or record.get('id') != BORROWED.get() or record.get('status') != 'RUNNING':
            raise ValueError('标准入口持锁记录已失效')
        yield
        return
    state.mkdir(mode=0o700, parents=True, exist_ok=True)
    with open(state / 'task.lock', 'a') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | (0 if blocking else fcntl.LOCK_NB))
        except BlockingIOError as error:
            raise ValueError('已有构建、启动、升级、恢复或归档操作正在执行') from error
        try:
            yield
        finally:
            fcntl.flock(lock, fcntl.LOCK_UN)


@contextmanager
def borrow(state, identifier):
    """仅在受控CLI内部借用标准入口锁, HTTP和后台工作进程不能继承该能力."""
    if not identifier:
        yield
        return
    if str(uuid.UUID(identifier)) != identifier:
        raise ValueError('标准入口锁标识无效')
    record = read_record(state)
    if not record or record.get('id') != identifier or record.get('status') != 'RUNNING':
        raise ValueError('标准入口尚未持有维护锁')
    # 本机安装检查只读挂载维护状态, 只探测已存在的锁文件.
    if not (state / 'task.lock').is_file():
        raise ValueError('标准入口锁进程已经中断')
    with open(state / 'task.lock', 'rb') as probe:
        try:
            fcntl.flock(probe, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            pass
        else:
            fcntl.flock(probe, fcntl.LOCK_UN)
            raise ValueError('标准入口锁进程已经中断')
    token = BORROWED.set(identifier)
    try:
        yield
    finally:
        BORROWED.reset(token)


def assert_source_idle(state, control):
    """中断的源码启动保持停写, 只允许下一次受锁保护的标准Start修复."""
    marker = control / 'source-maintenance'
    if marker.exists() and (not BORROWED.get() or marker.read_text() != BORROWED.get()):
        raise ValueError('上次标准启动未完成, 请通过标准Start重新检查和恢复')
    record = read_record(state)
    if record and record.get('status') == 'RUNNING' and record.get('id') != BORROWED.get():
        raise ValueError('标准构建或启动事务尚未结束')


def hold(state, control, identifier, action):
    """通过标准输入的存活期持锁, 父进程退出后保留中断记录及启动停写标记."""
    if str(uuid.UUID(identifier)) != identifier or action not in ('build', 'start', 'restart', 'install'):
        raise ValueError('标准入口锁参数无效')
    with locked(state):
        maintenance = control / 'maintenance'
        if maintenance.exists():
            previous_id = maintenance.read_text()
            if str(uuid.UUID(previous_id)) != previous_id:
                raise ValueError('维护停写标记无效, 保留现场')
            job_path = state / 'jobs' / previous_id / 'job.json'
            installed_path = state / 'installed.json'
            previous_job = json.loads(job_path.read_text()) if job_path.is_file() else {}
            installed = json.loads(installed_path.read_text()) if installed_path.is_file() else {}
            if action in ('build', 'install') or previous_job.get('status') != 'SUCCEEDED' or installed.get('jobId') != previous_id:
                raise ValueError('存在离线升级停写标记, 请先使用失败任务恢复入口')
            # 仅标准Start可在锁内重新核对已成功任务的健康并清除遗留标记.
        for path in (state / 'jobs').glob('*/job.json'):
            job = json.loads(path.read_text())
            if job.get('status') not in ('SUCCEEDED', 'FAILED_RECOVERED', 'FAILED', 'RESTORED', 'VALIDATED'):
                raise ValueError('存在未结束的升级或恢复任务')
        # 已取得真实互斥锁时允许重新构建, 不清除上次失败留下的停写标记.
        if action == 'install' and (state / 'installed.json').exists():
            if json.loads((state / 'installed.json').read_text()).get('mode') != 'SOURCE':
                raise ValueError('此环境已有发行安装记录, 不支持源码全新安装')
        record = {'id': identifier, 'action': action, 'status': 'RUNNING',
                  'startedAt': datetime.now(timezone.utc).isoformat()}
        write_record(state / 'local-operation.json', record)
        # Build不阻断业务, Start的停写标记覆盖迁移和应用替换直到健康核对完成.
        marker = control / 'source-maintenance'
        if action in ('start', 'restart'):
            control.mkdir(parents=True, exist_ok=True)
            marker.write_text(identifier)
            marker.chmod(0o644)
        print('READY', flush=True)
        # Windows PowerShell 可能在管道首行写入 UTF-8 签名, 仍要求完整成功指令.
        complete = sys.stdin.readline().removeprefix('\ufeff').strip() == 'SUCCESS'
        if complete and action != 'build':
            if marker.exists() and marker.read_text() == identifier:
                marker.unlink()
            if marker.exists() or maintenance.exists():
                complete = False
        record.update(status='SUCCEEDED' if complete else 'INTERRUPTED',
                      finishedAt=datetime.now(timezone.utc).isoformat())
        write_record(state / 'last-local-operation.json', record)
        (state / 'local-operation.json').unlink(missing_ok=True)
        if complete:
            print('COMPLETED', flush=True)


if __name__ == '__main__':
    try:
        hold(Path('/state'), Path('/control'), sys.argv[1], sys.argv[2])
    except Exception as error:
        print(str(error) if isinstance(error, ValueError) else '维护锁操作失败', file=sys.stderr, flush=True)
        sys.exit(1)
