"""源码重装的失败保护回归, 所有 Docker 调用均隔离."""

import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'deploy/maintenance'))
sys.path.insert(0, str(ROOT / 'deploy/tools'))
import reinstall


class ReinstallTests(unittest.TestCase):
    """使用临时部署目录检查保护范围及命令顺序."""

    original_confirm = staticmethod(reinstall.confirm)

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
        self.enterContext(patch.multiple(reinstall, DEPLOY=self.path, STATE=self.path, CONTROL=self.path,
                                         docker_api=self.api, verify_lock=Mock(), inventory=self.inventory,
                                         confirm=self.confirm))
        self.enterContext(patch.dict(os.environ, HOSTNAME='fixture', INSTALL_DIR='/deployment'))

    def test_resume_install(self):
        """中断后只续装, 不确认重装、不删除数据、不修改凭据."""
        (self.path / '.initializing').mkdir()
        for plan, code in [(self.plan, 3), (({}, {}), 4)]:
            self.inventory.return_value = plan
            self.assertEqual(reinstall.install('new'), code)
            self.confirm.assert_not_called()
            self.api.run.assert_not_called()
            self.assertEqual((self.path / '.env').read_text(), 'CARATCRAFT_ENV=local')

    def test_resume_incomplete(self):
        """残缺数据卷不能回落到清空流程."""
        (self.path / '.initializing').mkdir()
        self.inventory.return_value = ({}, {'mysql-data': self.volumes['mysql-data']})
        with self.assertRaises(ValueError):
            reinstall.install('new')
        self.confirm.assert_not_called()
        self.api.run.assert_not_called()

    def test_empty_install_without_prompt(self):
        """没有旧数据时跳过删除确认, 不执行容器及卷操作."""
        (self.path / '.env').unlink()
        self.inventory.return_value = ({}, {})
        self.assertEqual(reinstall.install('new'), 0)
        self.confirm.assert_not_called()
        self.api.run.assert_not_called()

    def test_only_local_files_need_no_confirmation(self):
        """仅有旧配置和标记时自动重新初始化, 保留已有备份."""
        self.inventory.return_value = ({}, {})
        (self.path / '.initialized').mkdir()
        self.assertEqual(reinstall.install('new'), 0)
        self.confirm.assert_not_called()
        self.api.run.assert_not_called()
        self.assertFalse((self.path / '.initialized').exists())
        self.assertFalse((self.path / '.env').exists())

    def test_stale_release_after_docker_reset(self):
        """引擎已清空时重新核对旧记录, 不因文件存在阻止首次安装."""
        self.enterContext(patch.dict(os.environ, CARATCRAFT_EMPTY_INSTALL='1'))
        record = self.path / 'private/installed.json'
        record.parent.mkdir()
        record.write_text('{}')
        self.inventory.return_value = ({}, {})
        self.assertEqual(reinstall.install('new'), 0)
        self.confirm.assert_not_called()
        self.api.run.assert_not_called()
        self.assertFalse(record.exists())

    def test_empty_check_race(self):
        """盘点后若重新出现数据卷, 不允许按空环境重置."""
        self.enterContext(patch.dict(os.environ, CARATCRAFT_EMPTY_INSTALL='1'))
        with self.assertRaisesRegex(ValueError, '资源'):
            reinstall.install('new')
        self.api.run.assert_not_called()

    def test_no_volume_skips_confirmation(self):
        """只有停止的服务时无需确认清空业务卷."""
        self.inventory.return_value = ({'nginx': 'web-id'}, {})
        self.api.inspect.return_value = {'State': {'Running': False}}
        self.assertEqual(reinstall.install('new'), 0)
        self.confirm.assert_not_called()

    def test_enter_confirms_once(self):
        """有上传卷时仅需一次回车, 其他输入取消."""
        upload = {'upload-data': self.volumes['upload-data']}
        for value, expected in (('', True), ('1234', False)):
            with patch('builtins.input', return_value=value) as prompt:
                self.assertEqual(type(self).original_confirm({}, upload), expected)
                prompt.assert_called_once()

    def test_cancel(self):
        """取消不操作容器, 不移除旧标记."""
        self.confirm.return_value = False
        self.assertEqual(reinstall.install('new'), 2)
        self.api.run.assert_not_called()
        self.assertEqual(self.marker.read_text(), 'old')
        self.assertTrue((self.path / '.env').exists())

    def test_missing_env_with_remaining_volumes(self):
        """重新拉取代码后只剩已核验的卷, 不依赖旧密码, 必须明确确认才重置."""
        (self.path / '.env').unlink()
        self.inventory.return_value = ({}, self.volumes)
        self.confirm.return_value = False
        self.assertEqual(reinstall.install('new'), 2)
        self.confirm.assert_called_once_with({}, self.volumes)
        self.api.run.assert_not_called()
        self.assertEqual(self.marker.read_text(), 'old')
        self.confirm.return_value = True
        self.assertEqual(reinstall.install('new'), 0)
        self.api.database.assert_not_called()
        self.assertEqual([call.args[0] for call in self.api.run.call_args_list], [
            ['docker', 'volume', 'rm', volume['Name']] for volume in self.volumes.values()])

    def test_missing_env_with_protected_application(self):
        """旧配置丢失时仍检查应用容器的运行模式, 阻止正式环境和未知模式."""
        (self.path / '.env').unlink()
        for env in (['CARATCRAFT_ENV=production'], [], ['CARATCRAFT_ENV=unknown']):
            with self.subTest(env=env), patch.object(reinstall, 'lines', side_effect=[[], ['platform-api']]):
                self.api.inspect.return_value = {
                    'Config': {'Labels': {reinstall.LABEL + 'project.working_dir': '/deployment'}, 'Env': env}}
                with self.assertRaisesRegex(ValueError, '正式业务环境|内测环境'):
                    self.read_inventory()
        self.api.run.assert_not_called()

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
        other = 'c' * 64
        self.api.request.side_effect = [self.api.request.return_value, {
            'Id': other, 'Name': '/other-container', 'State': {'Status': 'exited'}}]
        with patch.object(reinstall, 'lines', side_effect=[[name], [], [], [other]]):
            with self.assertRaisesRegex(ValueError, 'mysql-data.*其他容器.*other-container.*exited'):
                self.read_inventory()
        self.api.run.assert_not_called()

    def installer_inventory(self, *, share=False, missing=False):
        """模拟 Windows 旧库及继承项目标签的临时安装容器, 保留真实盘点逻辑."""
        db_id, installer_id = 'a' * 64, 'b' * 64
        hostname = installer_id[:12]
        self.enterContext(patch.dict(os.environ, HOSTNAME=hostname, CARATCRAFT_LOCAL_OPERATION='this-run',
                                     INSTALL_DIR=r'D:\code\CaratCraft\deploy'))
        volume = self.volumes['mysql-data']
        volume.update(Driver='local', Labels={reinstall.LABEL + 'project': reinstall.PROJECT,
                                              reinstall.LABEL + 'volume': 'mysql-data'})
        self.api.inspect.return_value = {
            'Id': db_id, 'State': {'Paused': False, 'Restarting': False},
            'Config': {'Labels': {reinstall.LABEL + 'project.working_dir': 'd:/code/caratcraft/deploy'}},
            'Mounts': [{'Name': volume['Name'], 'Destination': '/var/lib/mysql'}]}
        installer = {
            'Id': installer_id, 'Name': '/local-helper', 'HostConfig': {'AutoRemove': True},
            'State': {'Running': True, 'Status': 'running'},
            'Config': {'Hostname': hostname, 'Cmd': ['python', '-B', '/deployment/tools/reinstall.py'],
                       'Env': ['CARATCRAFT_LOCAL_OPERATION=this-run']}}
        self.api.request.side_effect = {
            '/volumes/' + volume['Name']: volume, '/containers/' + installer_id + '/json': installer
        }.__getitem__
        owned = [installer_id] if missing else [db_id, installer_id]
        users = [db_id, installer_id] if share else [db_id]
        self.enterContext(patch.object(reinstall, 'lines', side_effect=[
            [volume['Name']], ['platform-mysql', 'local-helper'], owned, users]))
        return installer

    def test_current_installer_is_not_a_service(self):
        """临时安装容器可以继承项目标签, 但不能进入停机和移除清单."""
        self.installer_inventory()
        self.assertEqual(self.read_inventory(), ({'mysql': 'a' * 64}, {'mysql-data': self.volumes['mysql-data']}))
        self.api.run.assert_not_called()

    def test_windows_reinstall_without_original_config(self):
        """同目录残留数据库且缺少配置时, 三次盘点都应识别本次安装容器."""
        (self.path / '.env').unlink()
        self.installer_inventory()
        self.api.inspect.return_value['State']['Running'] = False
        self.inventory.side_effect = self.read_inventory
        db_id, installer_id = 'a' * 64, 'b' * 64
        volume = self.volumes['mysql-data']
        reinstall.lines.side_effect = [[volume['Name']], ['platform-mysql', 'local-helper'],
                                       [db_id, installer_id], [db_id]] * 3
        self.assertEqual(reinstall.install('new'), 0)
        self.confirm.assert_called_once_with({'mysql': db_id}, {'mysql-data': volume})
        self.assertEqual([call.args[0] for call in self.api.run.call_args_list], [
            ['docker', 'rm', db_id], ['docker', 'volume', 'rm', volume['Name']]])

    def test_other_installer_blocks_reinstall(self):
        """不能仅凭镜像或命令放行其他操作, 提示容器名称且不泄露操作标识."""
        helper = self.installer_inventory()
        helper['Config']['Env'] = ['CARATCRAFT_LOCAL_OPERATION=other-run']
        with self.assertRaisesRegex(ValueError, 'local-helper.*running') as result:
            self.read_inventory()
        self.assertNotIn('other-run', str(result.exception))
        self.api.run.assert_not_called()

    def test_installer_cannot_share_business_data(self):
        """临时安装容器即使身份正确也不能引用旧库."""
        self.installer_inventory(share=True)
        with self.assertRaisesRegex(ValueError, 'mysql-data.*local-helper'):
            self.read_inventory()
        self.api.run.assert_not_called()

    def test_service_missing_from_project(self):
        """停止或删除前发现项目清单遗漏服务时仍须拒绝."""
        self.installer_inventory(missing=True)
        with self.assertRaisesRegex(ValueError, '盘点.*platform-mysql'):
            self.read_inventory()
        self.api.run.assert_not_called()

    def test_resource_change_after_stop(self):
        """停机后发现资源变化时恢复曾运行的服务, 不执行删除."""
        self.inventory.side_effect = [self.plan, self.plan, ({}, {})]
        with self.assertRaisesRegex(ValueError, '停止服务后'):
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

    def test_nonempty_marker_is_protected(self):
        """禁止递归删除标记目录中的未知文件."""
        marker = self.path / '.initialized'
        marker.mkdir()
        (marker / 'keep').write_text('keep')
        with self.assertRaisesRegex(ValueError, '空目录'):
            reinstall.install('new')
        self.api.run.assert_not_called()

    def test_reset_without_backup(self):
        """只确认一次, 直接重置内测库和引导配置, 保留已有备份与私有密钥."""
        self.api.inspect.return_value = {'State': {'Running': False}}
        preserved = ['backups/old.tar', 'private/runtime-secrets/service-settings.key',
                     'private/miniapp-release-profile.json', 'secrets/payment.pem']
        for name in [*preserved, *reinstall.CONFIG]:
            file = self.path / name
            file.parent.mkdir(parents=True, exist_ok=True)
            if not file.exists():
                file.write_text('fixture')
        for name in reinstall.MARKERS:
            (self.path / name).mkdir()
        self.assertEqual(reinstall.install('new'), 0)
        self.confirm.assert_called_once()
        self.assertEqual([call.args[0] for call in self.api.run.call_args_list], [
            ['docker', 'rm', 'db-id'],
            ['docker', 'volume', 'rm', 'platform-wxshop_mysql-data'],
            ['docker', 'volume', 'rm', 'platform-wxshop_redis-data'],
            ['docker', 'volume', 'rm', 'platform-wxshop_upload-data']])
        self.assertEqual(list((self.path / 'backups').iterdir()), [self.path / 'backups/old.tar'])
        for name in preserved:
            self.assertEqual((self.path / name).read_text(), 'fixture')
        for name in (*reinstall.CONFIG, *reinstall.MARKERS):
            self.assertFalse((self.path / name).exists())
        self.assertEqual(self.marker.read_text(), 'new')
