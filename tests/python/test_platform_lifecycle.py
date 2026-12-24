"""验证平台归档幂等、跨进程互斥及真实采样边界, 不接触现有业务库."""

from datetime import datetime, timedelta, timezone
import gzip
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import uuid

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'deploy/maintenance'))
import audit_archives as archives
import metrics
import operation_lock
import upgrades


class LifecycleTests(unittest.TestCase):
    """每例使用独立文件系统及内存请求替身, 文件锁使用真实子进程."""

    def setUp(self):
        """创建私有归档和控制标记目录, 不挂载Docker或真实数据卷."""
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        self.state = self.root / 'state'
        self.control = self.root / 'control'
        self.state_patch = patch.object(upgrades, 'STATE', self.state)
        self.control_patch = patch.object(upgrades, 'CONTROL', self.control)
        self.state_patch.start()
        self.control_patch.start()
        self.now = datetime(2026, 11, 29, 4, tzinfo=timezone.utc)
        self.record = {'id': 'a' * 32, 'createTime': '2024-01-02 10:00:00', 'operation': '已确认的安全摘要', 'result': 'SUCCESS'}
        self.records = [(self.record, 'b' * 64, 'BUSINESS')]

    def tearDown(self):
        """只清理本例临时目录并恢复模块变量."""
        self.state_patch.stop()
        self.control_patch.stop()
        self.temporary.cleanup()

    def holder(self, action):
        """启动真实持锁子进程, 标准输入管道控制完整操作生命周期."""
        identifier = str(uuid.uuid4())
        code = 'import sys; from pathlib import Path; sys.path.insert(0,sys.argv[1]); import operation_lock; operation_lock.hold(Path(sys.argv[2]),Path(sys.argv[3]),sys.argv[4],sys.argv[5])'
        process = subprocess.Popen([sys.executable, '-u', '-c', code, str(ROOT / 'deploy/maintenance'), str(self.state), str(self.control), identifier, action], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        self.assertEqual(process.stdout.readline().strip(), 'READY')
        return process, identifier

    def close_holder(self, process, message):
        """结束本例持锁子进程, 不影响其他程序."""
        output, errors = process.communicate(message, timeout=10)
        self.assertEqual(process.returncode, 0, errors)

    def test_process_lock_covers_build_and_borrowed_commands(self):
        """Build持锁时升级和归档均拒绝, 同一标准入口内部命令可以安全借锁."""
        process, identifier = self.holder('build')
        try:
            with self.assertRaises(ValueError):
                with upgrades.task_lock():
                    self.fail('跨进程锁失效')
            with operation_lock.borrow(self.state, identifier):
                with upgrades.task_lock():
                    upgrades.assert_idle()
            with self.assertRaises(ValueError):
                archives.run_once()
        finally:
            self.close_holder(process, 'SUCCESS\n')
        with upgrades.task_lock():
            upgrades.assert_idle()

    def test_interrupted_start_keeps_gate_until_successful_start(self):
        """父进程管道中断后Start停写标记保留, 重新标准启动成功才释放."""
        process, _ = self.holder('start')
        self.close_holder(process, '')
        self.assertTrue((self.control / 'source-maintenance').exists())
        with self.assertRaises(ValueError):
            upgrades.assert_idle()
        process, identifier = self.holder('start')
        try:
            with operation_lock.borrow(self.state, identifier):
                with upgrades.task_lock():
                    upgrades.assert_idle()
        finally:
            self.close_holder(process, 'SUCCESS\n')
        self.assertFalse((self.control / 'source-maintenance').exists())

    def test_reinstall_preserves_gate_until_confirmed_and_healthy(self):
        """构建和取消重装不得解开上次启动的停写标记, 同一锁内健康启动后再解开."""
        process, old = self.holder('start')
        self.close_holder(process, '')
        marker = self.control / 'source-maintenance'
        for action, result in [('build', 'SUCCESS'), ('install', 'FAILED')]:
            process, _ = self.holder(action)
            self.close_holder(process, result + '\n')
            self.assertEqual(marker.read_text(), old)
        process, identifier = self.holder('install')
        try:
            with operation_lock.borrow(self.state, identifier):
                marker.write_text(identifier)
        finally:
            self.close_holder(process, 'SUCCESS\n')
        self.assertFalse(marker.exists())

    def test_windows_install_completion(self):
        """Windows 管道首行可能携带签名, 只有本次维护解除后才回执成功."""
        marker = self.control / 'source-maintenance'
        self.control.mkdir(exist_ok=True)
        for own in (True, False):
            process, identifier = self.holder('install')
            marker.write_text(identifier if own else 'another-run')
            output, errors = process.communicate('\ufeffSUCCESS\r\n', timeout=10)
            self.assertEqual(process.returncode, 0, errors)
            self.assertEqual(output.strip(), 'COMPLETED' if own else '')
            self.assertEqual(marker.exists(), not own)

    def test_borrow_without_live_lock_rejected(self):
        """孤立持锁记录不能作为执行授权, 必须存在真实内核文件锁."""
        self.state.mkdir()
        identifier = str(uuid.uuid4())
        operation_lock.write_record(self.state / 'local-operation.json', {'id': identifier, 'status': 'RUNNING'})
        with self.assertRaisesRegex(ValueError, '进程已经中断'):
            with operation_lock.borrow(self.state, identifier):
                self.fail('孤立记录不应取得借锁能力')

    def test_archive_commit_before_delete_and_retry(self):
        """归档落盘后删除中断, 重试复用同一文件及日志ID索引."""
        with archives.connect() as database:
            with patch('docker_api.database', side_effect=RuntimeError('隔离删除中断')):
                with self.assertRaises(RuntimeError):
                    archives.archive_batch(database, self.records, archives.policy(), self.now)
            self.assertEqual(database.execute('SELECT COUNT(*) FROM records').fetchone()[0], 1)
            paths = list((archives.root() / 'archives').glob('*.jsonl.gz'))
            self.assertEqual(len(paths), 1)
            with gzip.open(paths[0], 'rt') as source:
                self.assertEqual(json.loads(source.readline()), self.record)
            with patch('docker_api.database', return_value='1'):
                self.assertEqual(archives.archive_batch(database, self.records, archives.policy(), self.now), 1)
            self.assertEqual(len(list(paths[0].parent.glob('*.jsonl.gz'))), 1)

    def test_corrupt_archive_never_deletes_online_record(self):
        """已归档文件损坏时停止清理, 原始在线记录由数据库继续保留."""
        with archives.connect() as database:
            with patch('docker_api.database', return_value='1'):
                archives.archive_batch(database, self.records, archives.policy(), self.now)
            path = next((archives.root() / 'archives').glob('*.jsonl.gz'))
            path.write_bytes(b'corrupt')
            with patch('docker_api.database') as request:
                with self.assertRaisesRegex(ValueError, '完整性'):
                    archives.archive_batch(database, self.records, archives.policy(), self.now)
                request.assert_not_called()

    def test_changed_online_record_preserved(self):
        """同一日志ID的内容发生变化时禁止按旧归档删除."""
        with archives.connect() as database:
            with patch('docker_api.database', return_value='1'):
                archives.archive_batch(database, self.records, archives.policy(), self.now)
            with patch('docker_api.database') as request:
                with self.assertRaisesRegex(ValueError, '冲突'):
                    archives.archive_batch(database, [(self.record, 'c' * 64, 'BUSINESS')], archives.policy(), self.now)
                request.assert_not_called()

    def test_disk_full_preserves_database(self):
        """空间不足时不创建有效归档索引, 不执行数据库删除."""
        with archives.connect() as database:
            with patch('shutil.disk_usage') as space, patch('docker_api.database') as request:
                space.return_value.free = 0
                with self.assertRaisesRegex(ValueError, '空间不足'):
                    archives.archive_batch(database, self.records, archives.policy(), self.now)
                self.assertEqual(database.execute('SELECT COUNT(*) FROM records').fetchone()[0], 0)
                request.assert_not_called()

    def test_expiry_and_restored_record_rearchive(self):
        """过期文件清理保留元数据, 以后重新出现的旧记录可安全归档."""
        with archives.connect() as database, patch('docker_api.database', return_value='1'):
            archives.archive_batch(database, self.records, archives.policy(), self.now)
            self.assertEqual(archives.expire_archives(database, self.now + timedelta(days=366)), 1)
            self.assertEqual(database.execute('SELECT state FROM archives').fetchone()[0], 'EXPIRED')
            archives.archive_batch(database, self.records, archives.policy(), self.now + timedelta(days=367))
            self.assertEqual(database.execute('SELECT state FROM archives').fetchone()[0], 'AVAILABLE')
            self.assertEqual(database.execute('SELECT COUNT(*) FROM records').fetchone()[0], 1)

    def test_schedule_catch_up_and_conservative_policy(self):
        """时区决定03点计划, 停机补最近计划, 历史未知类型不能采用短期限."""
        value = archives.policy()
        due, next_run = archives.schedule(datetime(2026,11,28,18,tzinfo=timezone.utc), value)
        self.assertEqual(due, '2026-11-28')
        self.assertTrue(next_run.startswith('2026-11-29T03:00:00+08:00'))
        value['onlineDays']['UNKNOWN'] = 180
        with self.assertRaises(ValueError): archives.validate_policy(value)

    def test_expiry_interruption_before_index_commit(self):
        """过期文件已删除而索引未提交时, 下一轮先续清理再重新归档重现的在线记录."""
        with archives.connect() as database, patch('docker_api.database', return_value='1'):
            archives.archive_batch(database, self.records, archives.policy(), self.now)
            saved = database.execute('SELECT * FROM archives').fetchone()
            archives.archive_path(saved['id']).unlink()
        with patch('docker_api.database', return_value='1'), patch.object(archives, 'candidates', side_effect=[self.records, []]):
            result = archives.run_once(self.now + timedelta(days=366))
        self.assertEqual(result['status'], 'SUCCESS')
        self.assertEqual(result['expiredArchives'], 1)
        self.assertEqual(result['deletedRecords'], 1)

    def test_policy_audit_recovers_same_event(self):
        """策略已落盘而审计中断时保留持久意图, 续跑使用同一个事件ID."""
        value = archives.policy()
        value['archiveDays'] = 366
        with patch('docker_api.database', side_effect=RuntimeError('隔离审计故障')):
            with self.assertRaises(RuntimeError): archives.save_policy(value)
        pending = json.loads((archives.root() / 'policy-change.json').read_text())
        self.assertEqual(archives.policy()['archiveDays'],366)
        with patch('docker_api.database') as database:
            archives.save_policy(value)
            self.assertEqual(database.call_count,1)
            self.assertIn(pending['id'].encode().hex(),database.call_args.args[0])
        self.assertFalse((archives.root() / 'policy-change.json').exists())
        value = archives.policy()
        value['timezone'] = '/etc/passwd'
        with self.assertRaises(ValueError): archives.validate_policy(value)

    def test_hardware_read_only_fixture(self):
        """Linux只读文件夹具验证CPU和AMD指标解析, 不代表真实硬件验收."""
        sensor = self.root / 'sys/class/hwmon/hwmon0'
        sensor.mkdir(parents=True)
        (sensor / 'name').write_text('coretemp')
        (sensor / 'temp1_input').write_text('42000')
        device = self.root / 'sys/class/drm/card0/device'
        device.mkdir(parents=True)
        for name, value in {'vendor':'0x1002', 'device':'0x1234', 'gpu_busy_percent':'31', 'mem_info_vram_total':'1024', 'mem_info_vram_used':'256'}.items(): (device/name).write_text(value)
        temperatures, graphics = metrics.hardware_snapshot(self.root / 'sys')
        self.assertEqual(temperatures[0]['celsius'],42)
        self.assertEqual(graphics[0]['utilizationPercent'],31)
        self.assertEqual(graphics[0]['memoryUsed'],256)
        self.assertIsNone(graphics[0]['temperature'])

    def test_history_gaps_and_future_not_filled(self):
        """仅保留最近一小时真实样本, 旧值、未来及坏时间都不能补入."""
        rows = [{'time':(self.now+timedelta(minutes=minutes)).isoformat(),'cpuPercent':None} for minutes in (-90,-30,10)]
        rows.append({'time':'invalid'})
        self.assertEqual(metrics.recent_history(rows,self.now),[rows[1]])


if __name__ == '__main__':
    unittest.main()
