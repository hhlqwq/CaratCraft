"""用真实旧维护镜像和签名载荷在隔离项目验证 0.1.4 到 0.1.5."""

import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path, PurePosixPath
import re
import secrets
import shutil
import time
import zipfile

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('platform_case', ROOT / 'tests/integration/test-platform-console.py')
case = importlib.util.module_from_spec(spec)
spec.loader.exec_module(case)
LEGACY_APP = 'wx0000000000001234'


def prepare_baseline(package, archived):
    """使用旧发行的镜像和迁移清单, 为句柄、网络和运行目录建立独立副本."""
    config, password = case.prepare()
    runtime = case.TEMP / 'private/runtime-secrets'
    runtime.parent.mkdir(mode=0o700)
    (case.TEMP / 'runtime').rename(runtime)
    compatibility = case.TEMP / 'official-compose.yml'
    shutil.copyfile(ROOT / 'deploy/docker-compose.yml', compatibility)
    existing = case.TEMP / 'baseline'
    with zipfile.ZipFile(package) as bundle:
        deployment = json.loads(bundle.read('deployment.json'))
        for item in bundle.infolist():
            if re.fullmatch(r'database/upgrade/[a-z0-9/-]+\.(?:sql|txt)', item.filename) and '..' not in PurePosixPath(item.filename).parts:
                target = existing / item.filename
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(bundle.read(item))
    for name, key in [('backend', 'BACKEND'), ('admin-ui', 'ADMIN_UI'), ('maintenance', 'MAINTENANCE')]:
        image = deployment[name]['id']
        assert re.fullmatch(r'sha256:[a-f0-9]{64}', image)
        metadata = json.loads(case.docker('image', 'inspect', image))[0]
        assert metadata['Config']['Labels']['org.opencontainers.image.version'] == '0.1.4'
        os.environ['CARATCRAFT_' + key + '_IMAGE'] = image
    for name, service in config['services'].items():
        for mount in service.get('volumes', []):
            if mount['target'] == '/run/secrets':
                mount['source'] = str(runtime)
            if mount['target'] == '/source/database/upgrade':
                mount['source'] = str(existing / 'database/upgrade')
        if name in ('platform-admin', 'platform-api'):
            service['environment'].update(CARATCRAFT_DEFAULT_BUSINESS_ORG='CC0001',
                                          WX_MINIAPP_APPID=LEGACY_APP, WX_MINIAPP_SECRET=archived)
    (case.TEMP / 'docker-compose.yml').write_text(json.dumps(config))
    return password


def verify_and_scope(package):
    """旧版验签原包, 仅将隔离项目与 Compose 摘要写入另签测试清单."""
    direct = case.TEMP / 'formal-package.zip'
    os.link(package, direct) if package.stat().st_dev == case.TEMP.stat().st_dev else shutil.copyfile(package, direct)
    code = '''from pathlib import Path
import shutil, packages
packages.COMPOSE_FILE = Path('/deployment/official-compose.yml')
out = Path('/state/verify-original-package')
manifest = packages.validate(Path('/deployment/formal-package.zip'), out, 'arm64')
assert manifest['version'] == '0.1.5' and manifest['minimumVersion'] == '0.1.4'
shutil.rmtree(out)
'''
    case.compose('exec', '-T', 'maintenance', 'python', '-c', code)
    case.checked('真实 v0.1.4 验签器通过正式 ARM64 包及原 Compose 契约')
    with zipfile.ZipFile(package) as original:
        manifest = json.loads(original.read('manifest.json'))
        manifest['deploymentProject'] = case.PROJECT
        manifest['deploymentContract']['composeSha256'] = hashlib.sha256(
            (case.TEMP / 'docker-compose.yml').read_bytes()).hexdigest()
        manifest_path = case.TEMP / 'scope-manifest.json'
        manifest_path.write_text(json.dumps(manifest))
        case.docker('run', '--rm', '--network', 'none',
                    '--mount', 'type=bind,source=' + str(case.TEMP) + ',target=/test',
                    '--mount', 'type=bind,source=' + str(ROOT / '.private/release-signing.pem') + ',target=/signing.pem,readonly',
                    os.environ['CARATCRAFT_MAINTENANCE_IMAGE'], 'openssl', 'pkeyutl', '-sign', '-rawin',
                    '-inkey', '/signing.pem', '-in', '/test/scope-manifest.json', '-out', '/test/scope-manifest.sig')
        scoped = case.TEMP / 'scoped-release.zip'
        with zipfile.ZipFile(scoped, 'x', compression=zipfile.ZIP_STORED) as output:
            output.write(manifest_path, 'manifest.json')
            output.write(case.TEMP / 'scope-manifest.sig', 'manifest.sig')
            for name in manifest['files']:
                with original.open(name) as source, output.open(name, 'w', force_zip64=True) as target:
                    shutil.copyfileobj(source, target, 1024 * 1024)
        return scoped


def wait_upgrade(base, token, identity):
    """在代理切换期间重连, 只接受任务实际成功状态."""
    end = time.monotonic() + 420
    previous = None
    while time.monotonic() < end:
        try:
            status, _, content = case.request(base, 'platform/jobs', token=token)
            jobs = json.loads(content).get('data') if status == 200 else None
        except (OSError, ValueError):
            jobs = None
        for job in jobs or []:
            if job['id'] != identity:
                continue
            if job['stage'] != previous:
                print('实际升级阶段: ' + job['stage'], flush=True)
                previous = job['stage']
            if job['status'] in ('FAILED', 'FAILED_RECOVERED', 'SUCCEEDED'):
                assert job['status'] == 'SUCCEEDED', (job['stage'], job.get('failureReason'))
                return
        time.sleep(2)
    raise TimeoutError('隔离升级未在时限内成功')


def service_checks(base, token, archived):
    """核对真实服务 API 的旧配置、身份保护、回退和脱敏审计."""
    root = 'platform/service-settings'

    def read(channel):
        """获取当前渠道的脱敏快照."""
        return case.api(base, root, token=token)['channels'][channel]

    def save(channel, revision, fields):
        """通过真实超管入口保存草稿."""
        return case.api(base, root + '/save', dict(channel=channel, revision=revision, fields=fields), token)

    def apply(channel, revision, rollback=False, accepted=True):
        """核对真实生效或回退结果."""
        payload = dict(channel=channel, revision=revision, confirmed=True, rollback=rollback)
        if accepted:
            return case.api(base, root + '/apply', payload, token)['revision']
        status, _, response = case.request(base, root + '/apply', payload, token)
        assert status in (200, 400) and json.loads(response)['code'] != 0
        return None

    mini = read('miniapp')
    case.checked('升级后旧版 AppID 和 AppSecret 继续可用且密码只显示布尔状态',
                 mini['active']['appid'] == LEGACY_APP and mini['active']['secret'] is True
                 and mini['activeRevision'] == 0 and archived not in json.dumps(mini))
    rotated, extra = secrets.token_hex(20), secrets.token_hex(20)
    created = save('miniapp', 0, {'appid': LEGACY_APP, 'secret': rotated})
    case.checked('新根密钥可写入认证密文草稿', not created['issues'] and created['revision'] == 1)
    active = apply('miniapp', 1)
    case.checked('不换身份可生效新密钥并回退到旧部署配置',
                 active == 2 and apply('miniapp', 2, rollback=True) == 3 and read('miniapp')['activeRevision'] == 0)
    case.database("INSERT INTO WX_USER(OPENID,MA_OPENID,NICKNAME,REGISTER_TIME) VALUES('release-mp-identity','release-mini-identity','隔离验收',NOW());")
    assert save('miniapp', 3, {'appid': 'wx0000000000009876'})['revision'] == 4
    apply('miniapp', 4, accepted=False)
    assert save('wechat-mp', 0, {'appid': 'wx0000000000009876', 'secret': extra})['revision'] == 1
    apply('wechat-mp', 1, accepted=False)
    case.checked('已知旧 AppID 与原 AppID 未知的历史账号都阻止绑定到另一身份',
                 read('miniapp')['active']['appid'] == LEGACY_APP and read('wechat-mp')['activeRevision'] == 0)
    assert save('addresses', 0, {'release': 'https://shop.example.test/a'})['issues']
    origins = {'local': 'http://127.0.0.1:8888', 'lan': '', 'trial': 'https://trial.example.test',
               'release': 'https://shop.example.test'}
    assert not save('addresses', 1, origins)['issues']
    revision = apply('addresses', 2)
    addresses = read('addresses')
    assert addresses['active'] == origins
    assert save('addresses', 3, {'release': 'https://pending.example.test'})['revision'] == 4
    case.checked('地址导出应跟随生效版本, 待生效地址独立',
                 read('addresses')['active']['release'] == origins['release'] and revision == 3)
    staging = case.TEMP / 'compiler'
    tool = staging / 'tools/maintenance/dev-env.cjs'
    tool.parent.mkdir(parents=True)
    shutil.copyfile(ROOT / 'tools/maintenance/dev-env.cjs', tool)
    (staging / 'apps/miniapp/config').mkdir(parents=True)
    (staging / 'deploy/private').mkdir(parents=True)
    config = staging / 'deploy/.env'
    original = 'CARATCRAFT_ENV=local\nNGINX_PORT=9999\nMINIAPP_PRODUCTION_ORIGIN=https://old.example.test\n'
    config.write_text(original)
    profile = dict(schemaVersion=1, revision=revision, origins=addresses['active'])
    (staging / 'deploy/private/miniapp-release-profile.json').write_text(json.dumps(profile))
    case.docker('run', '--rm', '--network', 'none', '--mount', 'type=bind,source=' + str(staging)
                + ',target=/workspace', '--workdir', '/workspace', 'm.daocloud.io/docker.io/library/node:24-alpine',
                'node', 'tools/maintenance/dev-env.cjs', 'miniapp')
    generated = (staging / 'apps/miniapp/config/environment.local.js').read_text()
    case.checked('现有编译工具使用已生效地址且不改写 deploy/.env', config.read_text() == original
                 and 'https://shop.example.test/platform-framework-api/app/' in generated
                 and 'https://trial.example.test/platform-framework-api/app/' in generated
                 and 'http://127.0.0.1:8888/platform-framework-api/app/' in generated
                 and 'old.example.test' not in generated and 'pending.example.test' not in generated)
    audit = case.database("SELECT CONCAT_WS('|',operation_type,target_id,result,summary,COALESCE(PARAMS,'')) FROM SYS_LOG WHERE operation_type LIKE 'SERVICE_%';")
    case.checked('成功、失败和回退审计包含渠道、操作类型及版本且无密钥',
                 'SERVICE_APPLY|miniapp|SUCCESS|请求版本 1，结果版本 2|' in audit
                 and 'SERVICE_ROLLBACK|miniapp|SUCCESS|请求版本 2，结果版本 3|' in audit
                 and 'SERVICE_APPLY|miniapp|FAILED|请求版本 4|' in audit
                 and 'SERVICE_DRAFT|wechat-mp|SUCCESS|请求版本 0，结果版本 1|' in audit
                 and all(secret not in audit for secret in (archived, rotated, extra)))


def main():
    """执行真包验签、受限升级、密钥保留和配置专项, 清理本随机项目容器及卷."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--package', type=Path, required=True)
    parser.add_argument('--baseline', type=Path, required=True)
    args = parser.parse_args()
    archived = secrets.token_hex(20)
    try:
        password = prepare_baseline(args.baseline.resolve(), archived)
        case.compose('up', '-d', '--no-build', '--pull', 'never', '--wait', '--wait-timeout', '120', 'mysql', 'redis', 'maintenance')
        case.maintenance('repair-permissions')
        case.compose('exec', '-T', 'maintenance', 'python', '-c',
                     'from pathlib import Path; import upgrades; upgrades.migrate(Path("/source"))')
        case.compose('up', '-d', '--no-build', '--pull', 'never', '--wait', '--wait-timeout', '120')
        case.maintenance('record-install')
        base = 'http://' + case.compose('port', 'nginx', '80')
        token = case.login(base, 'admin', password)
        fresh = 'A6' + secrets.token_hex(10)
        case.api(base, 'sys/user/password', {'password': password, 'newPassword': fresh}, token)
        token = case.login(base, 'admin', fresh)
        key = case.TEMP / 'private/service-settings.key'
        assert not key.exists()
        previous = case.database('SELECT COUNT(*) FROM CC_SCHEMA_MIGRATION WHERE applied_at IS NOT NULL;')
        case.compose('exec', '-T', 'maintenance', 'python', '-c',
                     'from pathlib import Path; Path("/uploads/release-015-sentinel").write_text("preserved")')
        scoped = verify_and_scope(args.package.resolve())
        job = case.upload_package(base, token, scoped)
        case.api(base, 'platform/confirm', {'id': job['id']}, token)
        wait_upgrade(base, token, job['id'])
        case.checked('0.1.4 到 0.1.5 的真实隔离升级成功', case.api(base, 'platform/release', token=token)['version'] == '0.1.5')
        case.checked('仅登记 0015 且上传文件仍在',
                     int(case.database('SELECT COUNT(*) FROM CC_SCHEMA_MIGRATION WHERE applied_at IS NOT NULL;')) == int(previous) + 1
                     and case.database("SELECT COUNT(*) FROM CC_SCHEMA_MIGRATION WHERE migration_id='0015-service-settings' AND applied_at IS NOT NULL;") == '1'
                     and case.compose('exec', '-T', 'maintenance', 'cat', '/uploads/release-015-sentinel') == 'preserved')
        readiness = case.api(base, 'platform/service-settings', token=token)
        case.checked('无需标准 Start, 超管升级后加密已就绪', readiness['encryptionReady'] is True)
        service_checks(base, token, archived)
        protection = '''import os, stat, service_keys
from pathlib import Path
p=Path('/deployment/private/service-settings.key')
q=p.parent/'runtime-secrets'/p.name
before=(p.read_bytes(),p.stat().st_mtime_ns,q.stat().st_mtime_ns)
service_keys.prepare()
assert before==(q.read_bytes(),p.stat().st_mtime_ns,q.stat().st_mtime_ns)
assert q.stat().st_uid==999 and stat.S_IMODE(q.stat().st_mode)==0o600
missing=Path('/deployment/missing-key-check')
missing.mkdir(mode=0o700)
try: service_keys.prepare(missing)
except ValueError: assert not (missing/'private'/p.name).exists()
else: raise AssertionError("密文存在时不能重新生成")
'''
        case.compose('exec', '-T', 'maintenance', 'python', '-c', protection)
        case.checked('重复准备不覆盖原密钥, 应用 UID 可读, 有密文时丢失密钥安全停止')
    finally:
        case.compose('down', '-v', '--remove-orphans')


if __name__ == '__main__':
    main()
