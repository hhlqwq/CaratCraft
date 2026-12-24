"""源码重装的失败保护回归, 所有 Docker 调用均隔离."""

import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'deploy/maintenance'))
sys.path.insert(0, str(ROOT / 'deploy/scripts'))
import reinstall


class ReinstallTests(unittest.TestCase):
    """使用临时部署目录检查保护范围及命令顺序."""

    def setUp(self):
        """接管所有外部操作, 模拟旧库和前一次中断的停写状态."""
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.path = Path(temporary.name)
        self.marker = self.path / 'source-maintenance'
        self.marker.write_text('old')
        (self.path / '.env').write_text('CARATCRAFT_ENV=local')
        self.api = Mock(PROJECT='platform-wxshop', NAMES=reinstall.docker_api.NAMES)
        self.api.inspect.return_value = {'State': {'Running': True}}
        self.volumes = {kind: {'Name': 'platform-wxshop_' + kind} for kind in reinstall.DATA}
        self.plan = ({'mysql': 'db-id'}, self.volumes)
        self.api.request.side_effect = lambda url: next(
            (v for v in self.volumes.values() if url.endswith(v['Name'])), {'Image': 'fixture'})
        self.read_inventory = reinstall.inventory
        self.inventory = Mock(return_value=self.plan)
        self.confirm = Mock(return_value=True)
        self.save = Mock()
        self.enterContext(patch.multiple(reinstall, DEPLOY=self.path, STATE=self.path, CONTROL=self.path,
                                         docker_api=self.api, verify_lock=Mock(), inventory=self.inventory,
                                         confirm=self.confirm, save_volume=self.save))
        self.enterContext(patch.dict(os.environ, HOSTNAME='fixture', INSTALL_DIR='/deployment'))

    def test_cancel(self):
        """取消不操作容器, 不移除旧标记."""
        self.confirm.return_value = False
        self.assertEqual(reinstall.install('new'), 2)
        self.api.run.assert_not_called()
        self.assertEqual(self.marker.read_text(), 'old')

    def test_protected_install(self):
        """已签名安装或正式配置不得重置."""
        (self.path / '.env').write_text('CARATCRAFT_ENV=production')
        with self.assertRaises(ValueError):
            reinstall.install('new')
        (self.path / '.env').write_text('CARATCRAFT_ENV=local')
        (self.path / 'private').mkdir()
        (self.path / 'private/installed.json').write_text('{}')
        with self.assertRaises(ValueError):
            reinstall.install('new')
        self.api.run.assert_not_called()

    def test_foreign_or_shared_volume(self):
        """同名的外部卷及被其他容器引用的项目卷都不能重装."""
        name = 'platform-wxshop_mysql-data'
        self.api.request.side_effect = None
        labels = {reinstall.LABEL + 'volume': 'mysql-data', reinstall.LABEL + 'project': 'elsewhere'}
        self.api.request.return_value = {'Name': name, 'Driver': 'local', 'Labels': labels}
        with patch.object(reinstall, 'lines', return_value=[name]), self.assertRaisesRegex(ValueError, '归属'):
            self.read_inventory()
        labels[reinstall.LABEL + 'project'] = reinstall.PROJECT
        with patch.object(reinstall, 'lines', side_effect=[[name], [], [], ['other-container']]):
            with self.assertRaisesRegex(ValueError, '其他容器'):
                self.read_inventory()
        self.api.run.assert_not_called()

    def test_backup_failure(self):
        """备份失败恢复曾运行的服务, 不执行删除."""
        self.save.side_effect = OSError('disk full')
        with self.assertRaises(OSError):
            reinstall.install('new')
        self.assertEqual([call.args[0][1] for call in self.api.run.call_args_list], ['stop', 'start'])
        self.assertEqual(self.marker.read_text(), 'old')
        self.assertTrue((self.path / '.env').exists())

    def test_inventory_changed(self):
        """确认前后清单不一致时拒绝执行."""
        self.inventory.side_effect = [self.plan, ({}, {})]
        with self.assertRaises(ValueError):
            reinstall.install('new')
        self.api.run.assert_not_called()

    def test_backup_before_remove(self):
        """先生成可核验清单, 保留上传卷及所有维护资源."""
        self.api.inspect.return_value = {'State': {'Running': False}}
        def save(info, folder, image):
            """返回本例的临时备份文件."""
            target = folder / (info['Name'] + '.tar')
            target.write_bytes(b'fixture')
            return target

        def record(command):
            """每次删除前必须已有校验清单."""
            self.assertTrue(list(self.path.glob('backups/*/SHA256SUMS')))

        self.save.side_effect = save
        self.api.run.side_effect = record
        reinstall.install('new')
        self.assertEqual([call.args[0] for call in self.api.run.call_args_list], [
            ['docker', 'rm', 'db-id'],
            ['docker', 'volume', 'rm', 'platform-wxshop_mysql-data'],
            ['docker', 'volume', 'rm', 'platform-wxshop_redis-data']])
        self.assertTrue(list(self.path.glob('backups/*/previous/.env')))
        self.assertEqual(self.marker.read_text(), 'new')
