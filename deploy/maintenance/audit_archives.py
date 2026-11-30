"""在维护私有卷分批归档安全审计字段, 校验落盘后才清理在线记录."""

from collections import defaultdict
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
import gzip
import hashlib
import json
import os
from pathlib import Path
import shutil
import sqlite3
import threading
import time
import uuid
from zoneinfo import ZoneInfo

import docker_api
import packages
import upgrades

DEFAULT_POLICY = {'timezone': 'Asia/Shanghai', 'hour': 3, 'archiveDays': 365,
                  'onlineDays': {'BUSINESS': 180, 'LOGIN': 180, 'SECURITY': 365,
                                 'ACCOUNT': 365, 'CONFIG': 365, 'MAINTENANCE': 1095, 'UNKNOWN': 1095}}
BATCH_SIZE = 500
CATEGORY_SQL = """CASE
 WHEN result IS NULL OR result NOT IN ('SUCCESS','FAILED') OR module IS NULL THEN 'UNKNOWN'
 WHEN module IN ('系统维护','日志管理') OR operation_type IN ('UPDATE','ARCHIVE','POLICY') THEN 'MAINTENANCE'
 WHEN operation_type='SECURITY' OR error_code IN ('401','403')
      OR (operation_type='LOGIN' AND result='FAILED') THEN 'SECURITY'
 WHEN module='账户与权限' OR OPERATION REGEXP '密码|权限|角色|岗位|账号|账户' THEN 'ACCOUNT'
 WHEN module='系统配置' OR OPERATION REGEXP '配置|设置' THEN 'CONFIG'
 WHEN operation_type='LOGIN' OR OPERATION REGEXP '登录|退出' THEN 'LOGIN'
 ELSE 'BUSINESS' END"""
FIELDS = {'id': 'ID', 'userName': 'USER_NAME', 'operation': 'OPERATION', 'time': 'TIME',
          'ip': 'IP', 'createTime': 'CREATE_TIME', 'scopeOrgNo': 'SCOPE_ORG_NO',
          'actorId': 'actor_id', 'actorType': 'actor_type', 'module': 'module',
          'operationType': 'operation_type', 'targetId': 'target_id', 'result': 'result',
          'summary': 'summary', 'errorCode': 'error_code'}
DOCUMENT_SQL = 'JSON_OBJECT(' + ','.join("'" + name + "'," + column for name, column in FIELDS.items()) + ')'


def root():
    """所有策略、归档及内部去重索引都位于不对Nginx挂载的维护持久卷."""
    folder = upgrades.STATE / 'logs'
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    return folder


@contextmanager
def connect():
    """SQLite仅维护文件状态及日志ID去重索引, 不复制在线审计内容或增加服务."""
    database = sqlite3.connect(root() / 'index.sqlite3', timeout=5)
    database.row_factory = sqlite3.Row
    database.execute('PRAGMA journal_mode=WAL')
    database.execute('PRAGMA synchronous=FULL')
    database.executescript('''CREATE TABLE IF NOT EXISTS archives (
        id TEXT PRIMARY KEY, category TEXT NOT NULL, month TEXT NOT NULL, checksum TEXT NOT NULL,
        count INTEGER NOT NULL, bytes INTEGER NOT NULL, created_at TEXT NOT NULL,
        expires_at TEXT NOT NULL, state TEXT NOT NULL);
        CREATE TABLE IF NOT EXISTS records (
        log_id TEXT PRIMARY KEY, archive_id TEXT NOT NULL, checksum TEXT NOT NULL);
        CREATE INDEX IF NOT EXISTS ix_record_archive ON records(archive_id);''')
    try:
        yield database
    finally:
        database.close()


def literal(value):
    """仅将程序已确认的值编码为MySQL十六进制文字, 不拼接外部SQL片段."""
    return "CONVERT(X'" + str(value).encode().hex() + "' USING utf8mb4) COLLATE utf8mb4_bin"


def policy():
    """读取已校验策略, 默认值只用于尚未配置的环境."""
    path = root() / 'policy.json'
    return validate_policy(json.loads(path.read_text()) if path.exists() else DEFAULT_POLICY)


def validate_policy(value):
    """保留天数与时区经过后端校验, 未分类历史记录不短于最长普通保留期."""
    if not isinstance(value, dict) or set(value) != set(DEFAULT_POLICY):
        raise ValueError('日志策略字段不完整')
    days = value['onlineDays']
    if not isinstance(days, dict) or set(days) != set(DEFAULT_POLICY['onlineDays']):
        raise ValueError('日志分类策略不完整')
    if any(type(number) is not int or not 30 <= number <= 3650 for number in [*days.values(), value['archiveDays']]):
        raise ValueError('日志保留期限必须为30到3650天')
    if days['UNKNOWN'] < max(days.values()):
        raise ValueError('未分类历史日志应采用最长在线保留期限')
    if type(value['hour']) is not int or not 0 <= value['hour'] <= 23:
        raise ValueError('执行小时必须为0到23')
    if not isinstance(value['timezone'], str) or len(value['timezone']) > 64:
        raise ValueError('日志计划时区无效')
    try:
        ZoneInfo(value['timezone'])
    except (ValueError, KeyError) as error:
        raise ValueError('日志计划时区无效') from error
    return json.loads(json.dumps(value))


def audit(action, result, summary, target=None, administrator=False, identifier=None):
    """归档、清理和策略变更写入原SYS_LOG, 不建立第二套可见审计."""
    actor = "(SELECT USER_NAME FROM SYS_USER WHERE USER_ID='1' AND ACCOUNT_TYPE='PLATFORM_ADMIN')" if administrator else "'系统维护'"
    event = literal(identifier) if identifier else "REPLACE(UUID(),'-','')"
    docker_api.database("INSERT IGNORE INTO SYS_LOG(ID,USER_NAME,OPERATION,METHOD,TIME,CREATE_TIME,actor_id,actor_type,module,operation_type,target_id,result,summary) VALUES(" + event + ','
                        + actor + ',' + literal(action) + ",'操作审计',0,NOW(),"
                        + ("'1'," if administrator else "NULL,")
                        + ("'PLATFORM_ADMIN'" if administrator else "'SYSTEM'")
                        + ",'日志管理','" + ('POLICY' if administrator else 'ARCHIVE') + "',"
                        + ('NULL' if target is None else literal(target)) + ',' + literal(result) + ',' + literal(summary) + ');')


def finish_policy_change():
    """持久策略意图恢复后补写同一个审计ID, 进程中断不会遗漏或重复成功事件."""
    path = root() / 'policy-change.json'
    if not path.exists():
        return
    pending = json.loads(path.read_text())
    value = validate_policy(pending['policy'])
    upgrades.atomic(root() / 'policy.json', value)
    names = {'BUSINESS':'普通业务','LOGIN':'登录退出','SECURITY':'安全异常','ACCOUNT':'账号权限',
             'CONFIG':'系统配置','MAINTENANCE':'软件维护','UNKNOWN':'历史未分类'}
    summary = ', '.join(names[key] + str(days) + '天' for key, days in value['onlineDays'].items())
    summary += ', 归档额外' + str(value['archiveDays']) + '天, 计划' + str(value['hour']) + '点, 时区' + value['timezone']
    audit('修改日志保留策略', 'SUCCESS', summary, administrator=True, identifier=pending['id'])
    path.unlink()


def save_policy(value):
    """策略修改与升级、归档共锁, 成功落盘后记录策略审计."""
    value = validate_policy(value)
    with upgrades.task_lock():
        upgrades.assert_idle()
        finish_policy_change()
        previous = policy()
        if previous != value:
            upgrades.atomic(root() / 'policy-change.json', {'id': uuid.uuid4().hex, 'policy': value})
            finish_policy_change()
        return policy()


def schedule(now, value):
    """明确返回所配置时区的最近到期日和下一次03点计划, 停机后补最近到期任务."""
    local = now.astimezone(ZoneInfo(value['timezone']))
    planned = local.replace(hour=value['hour'], minute=0, second=0, microsecond=0)
    due = planned if local >= planned else planned - timedelta(days=1)
    return due.date().isoformat(), (due + timedelta(days=1)).isoformat()


def status(page=1, size=20, category=None, month=None):
    """展示真实在线数量、InnoDB估算空间、私有归档规模和可用的策略状态."""
    value = policy()
    run_file = root() / 'status.json'
    last = json.loads(run_file.read_text()) if run_file.exists() else {'status': 'NEVER_RUN'}
    if type(page) is not int or not 1 <= page <= 100000 or size not in (10,20,50,100):
        raise ValueError('归档分页参数无效')
    if category and category not in DEFAULT_POLICY['onlineDays']:
        raise ValueError('归档分类无效')
    if month:
        try:
            if datetime.strptime(month, '%Y-%m').strftime('%Y-%m') != month:
                raise ValueError()
        except ValueError as error:
            raise ValueError('归档月份无效') from error
    online = docker_api.database("SELECT COUNT(*) FROM SYS_LOG; SELECT COALESCE(DATA_LENGTH+INDEX_LENGTH,0) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG';").splitlines()
    with connect() as database:
        totals = database.execute("SELECT COUNT(*),COALESCE(SUM(bytes),0) FROM archives WHERE state='AVAILABLE'").fetchone()
        conditions, values = [], []
        for key, selected in (('category', category), ('month', month)):
            if selected:
                conditions.append(key + '=?')
                values.append(selected)
        where = ' WHERE ' + ' AND '.join(conditions) if conditions else ''
        total = database.execute('SELECT COUNT(*) FROM archives' + where, values).fetchone()[0]
        records = [dict(row) for row in database.execute('SELECT * FROM archives' + where + ' ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?', [*values, size, (page-1)*size])]
    due, next_run = schedule(datetime.now(timezone.utc), value)
    schedule_path = root() / 'schedule.json'
    scheduled = json.loads(schedule_path.read_text()) if schedule_path.exists() else {}
    return {'onlineCount': int(online[0]), 'onlineBytes': int(online[1]), 'onlineBytesEstimated': True,
            'archiveCount': totals[0], 'archiveBytes': totals[1], 'policy': value, 'lastRun': last,
            'policyAuditPending': (root() / 'policy-change.json').exists(),
            'maintenanceActive': any((upgrades.CONTROL / name).exists() for name in ('maintenance', 'source-maintenance')),
            'nextRunAt': next_run, 'nextAttemptAt': scheduled.get('nextAttemptAt'), 'scheduleMessage': scheduled.get('message'),
            'catchUpPending': last.get('scheduledDate', '') < due,
            'archives': records, 'archiveTotal': total, 'archiveProjection': '只包含已公开的安全审计字段, 不包含历史请求参数及方法原文'}


def archive_path(identifier):
    """文件标识只接受UUID, 下载路径不从请求或归档清单拼接."""
    if str(uuid.UUID(identifier)) != identifier:
        raise ValueError('归档标识无效')
    return root() / 'archives' / (identifier + '.jsonl.gz')


def verify_file(record):
    """校验压缩文件摘要和逐行记录数量, 缺失或损坏时绝不清理在线日志."""
    path = archive_path(record['id'])
    if not path.is_file() or path.is_symlink() or packages.digest(path) != record['checksum']:
        raise ValueError('日志归档缺失或完整性校验失败, 保留在线记录')
    count = 0
    with gzip.open(path, 'rt', encoding='utf-8') as source:
        for line in source:
            value = json.loads(line)
            if not isinstance(value, dict) or 'id' not in value:
                raise ValueError('日志归档内容异常')
            count += 1
    if count != record['count']:
        raise ValueError('日志归档记录数量不符')
    return path


def open_download(identifier):
    """下载前确认私有索引、未过期状态及完整性, 打开文件句柄后才释放互斥锁."""
    with upgrades.task_lock():
        with connect() as database:
            record = database.execute("SELECT * FROM archives WHERE id=? AND state='AVAILABLE'", (identifier,)).fetchone()
        if not record or datetime.fromisoformat(record['expires_at']) <= datetime.now(timezone.utc):
            raise ValueError('归档不存在或已过期')
        path = verify_file(record)
        return open(path, 'rb'), record['bytes']


def candidates(value, clock=None):
    """仅查询达到各自保留期限的500条安全投影, 日期索引缩小扫描范围."""
    current = 'NOW()' if clock is None else literal(clock)
    cutoff = 'CASE category ' + ' '.join("WHEN '" + category + "' THEN " + current + ' - INTERVAL ' + str(days) + ' DAY' for category, days in value['onlineDays'].items()) + ' END'
    query = 'SELECT SHA2(CAST(document AS CHAR),256),document,category FROM (SELECT ' + DOCUMENT_SQL + ' AS document,' + CATEGORY_SQL + ' AS category,CREATE_TIME,ID FROM SYS_LOG WHERE CREATE_TIME<' + current + ' - INTERVAL ' + str(min(value['onlineDays'].values())) + ' DAY) pending WHERE CREATE_TIME<' + cutoff + ' ORDER BY CREATE_TIME,ID LIMIT ' + str(BATCH_SIZE) + ';'
    records = []
    for line in docker_api.database(query).splitlines():
        checksum, document, category = line.split('\t')
        record = json.loads(document)
        records.append((record, checksum, category))
    return records


def persist_group(database, category, month, records, value, now):
    """确定性命名压缩归档, 落盘及校验后用单个索引事务登记每条日志的归档来源."""
    content = ''.join(json.dumps(record, ensure_ascii=False, sort_keys=True, separators=(',', ':')) + '\n' for record, _, _ in records).encode()
    identifier = str(uuid.uuid5(uuid.NAMESPACE_URL, category + month + hashlib.sha256(content).hexdigest()))
    path = archive_path(identifier)
    path.parent.mkdir(mode=0o700, exist_ok=True)
    if shutil.disk_usage(root()).free < len(content) * 2 + 64 * 1024**2:
        raise ValueError('日志归档空间不足, 在线日志未删除')
    temporary = path.with_suffix('.part')
    with open(temporary, 'wb', opener=lambda name, flags: os.open(name, flags, 0o600)) as output:
        with gzip.GzipFile(filename='', mode='wb', fileobj=output, mtime=0) as zipped:
            zipped.write(content)
        output.flush()
        os.fsync(output.fileno())
    temporary.replace(path)
    record = {'id': identifier, 'category': category, 'month': month, 'checksum': packages.digest(path),
              'count': len(records), 'bytes': path.stat().st_size, 'created_at': now.isoformat(),
              'expires_at': (now + timedelta(days=value['archiveDays'])).isoformat(), 'state': 'AVAILABLE'}
    upgrades.atomic(path.with_suffix('.manifest.json'), record)
    verify_file(record)
    with database:
        database.execute('INSERT OR REPLACE INTO archives VALUES(:id,:category,:month,:checksum,:count,:bytes,:created_at,:expires_at,:state)', record)
        for item, checksum, _ in records:
            database.execute('INSERT INTO records VALUES(?,?,?)', (item['id'], identifier, checksum))


def archive_batch(database, records, value, now):
    """已归档日志在恢复重现时复用原文件, 摘要冲突保持在线并告警."""
    groups = defaultdict(list)
    verified = set()
    for record, checksum, category in records:
        saved = database.execute('SELECT r.checksum,a.* FROM records r JOIN archives a ON a.id=r.archive_id WHERE log_id=?', (record['id'],)).fetchone()
        if saved:
            source = database.execute('SELECT checksum FROM records WHERE log_id=?', (record['id'],)).fetchone()[0]
            if source != checksum:
                raise ValueError('已归档记录与在线内容冲突, 停止清理')
            if saved['id'] not in verified:
                archive = database.execute('SELECT * FROM archives WHERE id=?', (saved['id'],)).fetchone()
                verify_file(archive)
                verified.add(saved['id'])
        else:
            groups[(category, record['createTime'][:7])].append((record, checksum, category))
    for (category, month), items in groups.items():
        persist_group(database, category, month, items, value, now)
    conditions = ['(ID=' + literal(record['id']) + ' AND SHA2(CAST(' + DOCUMENT_SQL + ' AS CHAR),256)=' + literal(checksum) + ')' for record, checksum, _ in records]
    result = docker_api.database('DELETE FROM SYS_LOG WHERE ' + ' OR '.join(conditions) + '; SELECT ROW_COUNT();')
    return int(result.splitlines()[-1])


def expire_archives(database, now):
    """只清理已经超过额外保留期限的文件, 元数据保留已过期状态供查询."""
    expired = database.execute("SELECT * FROM archives WHERE state='AVAILABLE' AND expires_at<=?", (now.isoformat(),)).fetchall()
    for record in expired:
        path = archive_path(record['id'])
        path.unlink(missing_ok=True)
        path.with_suffix('.manifest.json').unlink(missing_ok=True)
        with database:
            database.execute('DELETE FROM records WHERE archive_id=?', (record['id'],))
            database.execute("UPDATE archives SET state='EXPIRED' WHERE id=?", (record['id'],))
    return len(expired)


def run_once(now=None, clock=None):
    """单次归档与数据库升级共锁, 完成每批后给出实际进度, 中断后按ID索引幂等续跑."""
    now = now or datetime.now(timezone.utc)
    with upgrades.task_lock():
        upgrades.assert_idle()
        value = policy()
        previous = root() / 'status.json'
        if previous.exists() and json.loads(previous.read_text()).get('status') == 'RUNNING':
            count = json.loads(previous.read_text()).get('deletedRecords',0)
            audit('恢复中断的日志归档', 'FAILED', '前次进程未完成, 已校验清理' + str(count) + '条, 正按私有持久索引续跑')
        due, _ = schedule(now, value)
        running = {'status': 'RUNNING', 'startedAt': now.isoformat(), 'scheduledDate': due,
                   'archivedRecords': 0, 'deletedRecords': 0}
        upgrades.atomic(root() / 'status.json', running)
        try:
            with connect() as database:
                # 先续完过期清理, 中断在文件删除和索引提交之间时不会阻塞恢复重现的日志.
                running['expiredArchives'] = expire_archives(database, now)
                while True:
                    records = candidates(value, clock)
                    if not records:
                        break
                    deleted = archive_batch(database, records, value, now)
                    running['archivedRecords'] += len(records)
                    running['deletedRecords'] += deleted
                    if deleted != len(records):
                        raise ValueError('归档后在线记录发生变化, 已停止后续清理')
                    upgrades.atomic(root() / 'status.json', running)
                    print('日志归档实际进度: 已校验并清理 ' + str(running['deletedRecords']) + ' 条', flush=True)
                    time.sleep(0.05)
            audit('日志归档及清理', 'SUCCESS', '已归档并校验' + str(running['deletedRecords']) + '条, 清理过期归档' + str(running['expiredArchives']) + '份')
            running.update(status='SUCCESS', finishedAt=datetime.now(timezone.utc).isoformat())
        except Exception as error:
            print(f'CC_MAINT ERROR AUDIT_ARCHIVE {type(error).__name__}', flush=True)
            running.update(status='FAILED', finishedAt=datetime.now(timezone.utc).isoformat(),
                           message=str(error) if isinstance(error, ValueError) else '归档执行失败, 已保留未清理的在线日志')
            if isinstance(error, OSError) and error.errno == 28:
                running['message'] = '私有归档存储空间不足, 已保留在线日志'
            try:
                audit('日志归档及清理', 'FAILED', running['message'])
            except Exception:
                print('日志归档失败且审计写入暂不可用, 私有状态已保留', flush=True)
            raise
        finally:
            upgrades.atomic(root() / 'status.json', running)
        return running


def schedule_loop():
    """每日按显式时区执行并补最近错过的计划, 忙时等待, 失败15分钟后重试."""
    retry_at = 0.0
    while True:
        try:
            if (root() / 'policy-change.json').exists():
                with upgrades.task_lock():
                    upgrades.assert_idle()
                    finish_policy_change()
            value = policy()
            due, _ = schedule(datetime.now(timezone.utc), value)
            path = root() / 'status.json'
            last = json.loads(path.read_text()) if path.exists() else {}
            if (last.get('status') != 'SUCCESS' or last.get('scheduledDate', '') < due) and time.monotonic() >= retry_at:
                run_once()
                retry_at = 0.0
                (root() / 'schedule.json').unlink(missing_ok=True)
        except ValueError as error:
            # 互斥繁忙不制造失败审计, 归档本身的失败已经落盘.
            print('日志计划等待或告警: ' + str(error), flush=True)
            retry_at = time.monotonic() + 900
            upgrades.atomic(root() / 'schedule.json', {'message': str(error), 'nextAttemptAt': (datetime.now(timezone.utc)+timedelta(minutes=15)).isoformat()})
        except Exception:
            print('日志计划暂不可用, 将重试, 在线日志保留', flush=True)
            retry_at = time.monotonic() + 900
            upgrades.atomic(root() / 'schedule.json', {'message': '日志计划暂不可用, 在线记录保留', 'nextAttemptAt': (datetime.now(timezone.utc)+timedelta(minutes=15)).isoformat()})
        time.sleep(60)
