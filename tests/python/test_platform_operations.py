"""验证环节凭证、日志去重及私有诊断包的边界."""

from datetime import timedelta
import json
from pathlib import Path
import sys
import tempfile
import time
import unittest
from unittest.mock import patch
import uuid
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'deploy/maintenance'))
import diagnostics
import progress
import runtime_logs
import upgrades


class OperationsTest(unittest.TestCase):
    """使用临时私有卷夹具, 无业务库或Docker连接."""

    def setUp(self):
        """隔离持久状态根目录."""
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        state = patch.object(upgrades, 'STATE', Path(self.directory.name))
        state.start()
        self.addCleanup(state.stop)

    def test_progress_ticket_bound_and_restart_safe(self):
        """篡改任务编号、换密钥及过期均拒绝, 正常状态只输出允许字段."""
        key = b'fixture-only-key'
        grant = progress.issue(key)
        identifier = grant['id']
        upgrades.atomic(upgrades.job_path(identifier), {'id': identifier, 'status': 'RUNNING',
                        'manifest': {'private': 'never return'}, 'events': []})
        self.assertEqual(progress.read(key, grant['ticket']), {'id': identifier, 'status': 'RUNNING', 'events': [], 'recoveryRequired': False})
        with self.assertRaises(PermissionError):
            progress.read(b'other-key', grant['ticket'])
        with self.assertRaises(PermissionError):
            progress.read(key, grant['ticket'].replace(identifier, str(uuid.uuid4())))
        with patch.object(progress.time, 'time', return_value=time.time()+progress.LIFETIME+1):
            with self.assertRaises(PermissionError):
                progress.read(key, grant['ticket'])

    def test_incremental_projection_replacement_and_deduplication(self):
        """重复采集只留一份安全投影, 容器更换仍保留旧记录."""
        stamp = runtime_logs.stamp()
        trace = 'f' * 32
        raw = (stamp+' '+json.dumps({'trace':trace,'method':'GET','route':'app/goods/count',
                                   'status':503,'seconds':0.8,'request':'token=hidden'})).encode()
        with patch('docker_api.inspect', side_effect=[{'Id': 'a' * 64}, {'Id': 'a' * 64}, {'Id': 'b' * 64}]), \
                patch('docker_api.log_lines', return_value=([raw], False)) as logs:
            for _ in range(3):
                runtime_logs.collect_service('nginx')
            self.assertIn('since=', logs.call_args.args[1])
        rows = runtime_logs.query('nginx', trace=trace)['records']
        self.assertEqual(len(rows), 2)
        self.assertEqual(rows[0]['detail']['route'], 'app/goods/count')
        self.assertNotIn('hidden', json.dumps(rows))

    def test_java_level_alignment_and_client_event(self):
        """真实日志等级对齐空格及客户端安全诊断可正常投影."""
        trace = 'd' * 32
        line = (runtime_logs.stamp() + ' 2026-11-29 12:00:00.000 WARN  platform-admin '
                'com.platform.config.ClientDiagnostics trace=' + trace +
                ' CC_CLIENT web js-error platform 0.1.2 web ' + trace).encode()
        with patch('docker_api.inspect', return_value={'Id': 'a' * 64}), \
                patch('docker_api.log_lines', return_value=([line], False)):
            runtime_logs.collect_service('platform-admin')
        records = runtime_logs.query('web', trace=trace)['records']
        self.assertEqual(len(records), 1)
        self.assertEqual(records[0]['detail']['type'], 'js-error')

    def test_limit_expire_and_low_disk(self):
        """过期和数量上限均会清理, 低磁盘停止添加且保留已采集日志."""
        with runtime_logs.database() as db, patch.object(runtime_logs, 'MAX_ROWS', 2):
            for index in range(4):
                timestamp = runtime_logs.stamp(timedelta(days=-8) if index == 0 else timedelta())
                db.execute('INSERT INTO entry VALUES(?,?,?,?,?,?)',
                           (str(index),'mysql',timestamp,'INFO','','{}'))
            runtime_logs.trim(db)
            self.assertEqual(db.execute('SELECT id FROM entry ORDER BY id').fetchall()[0][0], '2')
        with patch('shutil.disk_usage') as usage, patch('docker_api.inspect') as inspect:
            usage.return_value.free = 0
            self.assertEqual(runtime_logs.collect(('mysql',))['mysql'], '私有卷空间不足')
            inspect.assert_not_called()

    def test_failed_upgrade_and_restore_keep_write_gate(self):
        """迁移失败且一致恢复失败时保留任务停写, 并将错误诊断保存到私有运行日志."""
        identifier = str(uuid.uuid4())
        original = {'deployment': {}}
        job = {'id': identifier, 'status': 'QUEUED', 'stage': 'QUEUED', 'original': original,
               'manifest': {'files': {}, 'deployment': {}, 'architecture': 'arm64',
                            'version': '0.1.3'}, 'events': []}
        upgrades.atomic(upgrades.job_path(identifier), job)
        with patch.object(upgrades, 'CONTROL', Path(self.directory.name) / 'control'), \
                patch.object(upgrades, 'preflight'), patch.object(upgrades, 'verify_images'), \
                patch.object(upgrades, 'compose'), patch.object(upgrades, 'assert_applications_stopped'), \
                patch.object(upgrades, 'backup'), patch.object(upgrades, 'migrate', side_effect=RuntimeError('fixture')), \
                patch.object(upgrades, 'restore', side_effect=OSError('fixture')):
            upgrades.run_job(identifier)
            result = upgrades.load_job(identifier)
            self.assertEqual(result['stage'], 'RECOVERY_FAILED')
            self.assertEqual(result['status'], 'FAILED')
            self.assertEqual((upgrades.CONTROL / 'maintenance').read_text(), identifier)
        events = runtime_logs.query('maintenance')['records']
        self.assertEqual({entry['detail']['event'] for entry in events}, {'MIGRATING', 'RESTORING'})

    def test_diagnostics_privacy_expiry_and_safe_path(self):
        """只下载有界白名单ZIP, 超期和任意路径请求拒绝."""
        with patch.object(diagnostics, 'snapshot', return_value={'release': {'version': '0.1.2'}}):
            result = diagnostics.create(24)
        with diagnostics.download(result['id'])[0] as source, zipfile.ZipFile(source) as archive:
            self.assertEqual(len(archive.namelist()), 10)
            self.assertNotIn('database.sql', archive.namelist())
        with self.assertRaises(ValueError):
            diagnostics.download('../../secrets')
        with patch.object(diagnostics, 'TTL', timedelta(seconds=-1)):
            diagnostics.cleanup()
            with self.assertRaises(ValueError):
                diagnostics.download(result['id'])


if __name__ == '__main__':
    unittest.main()
