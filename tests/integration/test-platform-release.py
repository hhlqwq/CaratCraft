"""平台发行专项只使用独立六服务、数据库、卷及账号, 不连接人工验收环境."""

from datetime import datetime, timedelta
import gzip
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
from urllib.error import HTTPError
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('platform_case', ROOT / 'tests/integration/test-platform-console.py')
case = importlib.util.module_from_spec(spec)
spec.loader.exec_module(case)


def legacy_configuration(config):
    """从已审查基线复制旧初始化及迁移, 固定使用保留的真实0.1.0镜像."""
    baseline = case.TEMP / 'baseline'
    paths = subprocess.check_output(['git', 'ls-tree', '-r', '--name-only', '63777b1', 'database/init', 'database/upgrade'], cwd=ROOT, text=True).splitlines()
    for relative in paths:
        target = baseline / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(subprocess.check_output(['git', 'show', '63777b1:' + relative], cwd=ROOT))
    images = {'platform-admin': ('BACKEND', 'backend'), 'platform-api': ('BACKEND', 'backend'), 'nginx': ('ADMIN_UI', 'admin-ui'), 'maintenance': ('MAINTENANCE', 'maintenance')}
    for name, service in config['services'].items():
        if name in images:
            variable, component = images[name]
            service['image'] = '${CARATCRAFT_' + variable + '_IMAGE:-carat-craft-' + component + ':0.1.0-acceptance}'
        for mount in service.get('volumes', []):
            if mount['target'] == '/caratcraft-init': mount['source'] = str(baseline / 'database/init')
            if mount['target'] == '/source/database/upgrade': mount['source'] = str(baseline / 'database/upgrade')
    (case.TEMP / 'docker-compose.yml').write_text(json.dumps(config))


def maintenance_python(code):
    """只向本轮随机项目内的维护容器执行固定测试代码."""
    return case.compose('exec', '-T', 'maintenance', 'python', '-c', code)


def archive_checks(base, token):
    """真实MySQL验证分级保留、分批归档、隐私投影、幂等和失败保留."""
    clock = datetime.strptime(case.database("SELECT DATE_FORMAT(NOW(),'%Y-%m-%d %H:%i:%s');"), '%Y-%m-%d %H:%M:%S')
    rows, archived, retained = [], [], []
    descriptions = [('business',501,190,'系统操作','CHANGE','SUCCESS','业务样本',True),
        ('login',1,190,'身份认证','LOGIN','SUCCESS','登录',True),
        ('security',1,366,'身份认证','LOGIN','FAILED','登录失败',True),
        ('account',1,366,'账户与权限','CHANGE','SUCCESS','账号变更',True),
        ('config',1,366,'系统配置','CHANGE','SUCCESS','系统配置变更',True),
        ('maintenance',1,1100,'系统维护','UPDATE','SUCCESS','版本维护',True),
        ('unknown',1,1100,None,None,None,'历史操作',True),
        ('keep-security',1,190,'身份认证','LOGIN','FAILED','登录失败',False),
        ('keep-account',1,300,'账户与权限','CHANGE','SUCCESS','账号变更',False),
        ('keep-unknown',1,500,None,None,None,'历史操作',False),
        ('keep-legacy-account',1,500,None,None,None,'修改密码',False),
        ('keep-recent',1,170,'系统操作','CHANGE','SUCCESS','业务样本',False)]
    def literal(value):
        """隔离夹具中的文字采用十六进制SQL值, 不拼接不受控参数."""
        return 'NULL' if value is None else 'CONVERT(0x' + str(value).encode().hex() + ' USING utf8mb4) COLLATE utf8mb4_bin'
    for name, number, days, module, kind, result, action, expired in descriptions:
        created = (clock - timedelta(days=days)).strftime('%Y-%m-%d %H:%M:%S')
        for index in range(number):
            identifier = hashlib.md5((case.PROJECT + name + str(index)).encode()).hexdigest()
            values = [identifier, 'archive-fixture', action, 'legacy-method', 'should-not-leak-private-parameter', 0, '192.0.2.10', created, 'CC0001', 'fixture', 'MERCHANT_ADMIN', module, kind, result, '隔离安全摘要']
            rows.append((identifier, '(' + ','.join(literal(value) for value in values) + ')'))
            (archived if expired else retained).append(identifier)
    insert = 'INSERT INTO SYS_LOG(ID,USER_NAME,OPERATION,METHOD,PARAMS,TIME,IP,CREATE_TIME,SCOPE_ORG_NO,actor_id,actor_type,module,operation_type,result,summary) VALUES '
    case.database(insert + ','.join(row for _, row in rows) + ';')
    management = case.api(base, 'platform/logs/management', token=token)
    case.checked('日志管理来自真实在线数量和MySQL估算空间', management['onlineCount'] >= len(rows) and management['onlineBytesEstimated'])
    listing = case.api(base, 'platform/logs?page=1&pageSize=10', token=token)
    case.checked('日志每页条数实际生效', len(listing['records']) <= 10)
    unknown = case.api(base, 'platform/logs?result=UNKNOWN&pageSize=100', token=token)
    case.checked('历史未分类查询不篡改原结果', all(row['result'] not in ('SUCCESS','FAILED') for row in unknown['records']))
    output = maintenance_python('import audit_archives,json; print(json.dumps(audit_archives.run_once()))')
    result = json.loads(output.splitlines()[-1])
    case.checked('真实分级保留及超过500条分批归档', result['deletedRecords'] == len(archived))
    exists = case.database("SELECT ID FROM SYS_LOG WHERE USER_NAME='archive-fixture';").splitlines()
    case.checked('安全、账号和未知历史记录按各自期限保留', set(exists) == set(retained))
    management = case.api(base, 'platform/logs/management?pageSize=100', token=token)
    count = management['archiveCount']
    case.checked('私有归档按类别与月份登记', count >= 7 and all(row['month'] and row['category'] for row in management['archives']))
    identifiers = []
    for row in management['archives']:
        status, headers, content = case.request(base, 'platform/logs/archives/' + row['id'], token=token)
        case.checked('归档授权下载及校验 ' + row['category'], status == 200 and headers['Content-Type'].startswith('application/gzip') and hashlib.sha256(content).hexdigest() == row['checksum'])
        records = [json.loads(line) for line in gzip.decompress(content).decode().splitlines()]
        case.checked('归档仅含安全投影 ' + row['category'], b'should-not-leak' not in gzip.decompress(content) and all('params' not in item and 'method' not in item for item in records))
        identifiers.extend(item['id'] for item in records)
    case.checked('全部归档日志ID无丢失或重复', set(identifiers) == set(archived) and len(identifiers) == len(set(identifiers)))
    result = json.loads(maintenance_python('import audit_archives,json; print(json.dumps(audit_archives.run_once()))').splitlines()[-1])
    case.checked('重复执行不重复归档', result['deletedRecords'] == 0 and case.api(base,'platform/logs/management',token=token)['archiveCount'] == count)
    original = next(row for identifier,row in rows if identifier == archived[0])
    case.database(insert + original + ';')
    maintenance_python('import audit_archives; audit_archives.run_once()')
    case.checked('数据库恢复重现日志时复用已有归档', case.api(base,'platform/logs/management',token=token)['archiveCount'] == count and case.database("SELECT COUNT(*) FROM SYS_LOG WHERE ID='"+archived[0]+"';") == '0')
    case.database(insert + original + ';')
    maintenance_python('from pathlib import Path; import audit_archives; p=next((audit_archives.root()/"archives").glob("*.jsonl.gz")); (audit_archives.root()/"test-original.gz").write_bytes(p.read_bytes()); (audit_archives.root()/"test-target.txt").write_text(str(p)); p.write_bytes(b"corrupt")')
    # 损坏任意文件后确保要清理的记录指向该文件, 其在线原文从夹具精确恢复.
    damaged_ids = json.loads(maintenance_python('import audit_archives,json; from pathlib import Path; identifier=Path((audit_archives.root()/"test-target.txt").read_text()).name.split(".")[0];\nwith audit_archives.connect() as db: print(json.dumps([r[0] for r in db.execute("SELECT log_id FROM records WHERE archive_id=?",(identifier,))]))'))
    damaged = next((identifier,row) for identifier,row in rows if identifier in damaged_ids)
    case.database('DELETE FROM SYS_LOG WHERE ID='+literal(archived[0])+'; '+insert+damaged[1]+';')
    failure = maintenance_python('import audit_archives,json;\ntry: audit_archives.run_once()\nexcept ValueError: print("EXPECTED_FAILURE")')
    case.checked('归档损坏告警且不删除对应在线记录', 'EXPECTED_FAILURE' in failure and case.database('SELECT COUNT(*) FROM SYS_LOG WHERE ID='+literal(damaged[0])+';') == '1')
    maintenance_python('import audit_archives; from pathlib import Path; Path((audit_archives.root()/"test-target.txt").read_text()).write_bytes((audit_archives.root()/"test-original.gz").read_bytes()); audit_archives.run_once()')
    changed = management['policy']
    changed['archiveDays'] = 366
    case.api(base, 'platform/logs/policy', changed, token)
    case.checked('策略修改保存并进入统一审计', case.api(base,'platform/logs/management',token=token)['policy']['archiveDays'] == 366 and int(case.database("SELECT COUNT(*) FROM SYS_LOG WHERE OPERATION='修改日志保留策略' AND result='SUCCESS';")) == 1)
    invalid = json.loads(json.dumps(changed)); invalid['onlineDays']['UNKNOWN'] = 30
    case.checked('拒绝缩短未知历史到非保守期限', case.request(base,'platform/logs/policy',invalid,token)[0] in (400,500))
    case.checked('归档月份和分类实际过滤', len(case.api(base,'platform/logs/management?category=BUSINESS&pageSize=100',token=token)['archives']) >= 1 and all(row['category']=='BUSINESS' for row in case.api(base,'platform/logs/management?category=BUSINESS&pageSize=100',token=token)['archives']))
    return management['archives'][0]['id']


def feature_checks(base, token):
    """验证新增接口授权、六服务、降级和归档, 不修改真实业务表."""
    for attempt in range(15):
        monitor = case.api(base,'platform/monitor',token=token)
        if len(monitor.get('services',[])) == 6 and all(row.get('health')=='healthy' for row in monitor['services']): break
        time.sleep(2)
    case.checked('六服务均有真实监控且明确来源',len(monitor['services'])==6 and any(row['service']=='maintenance' for row in monitor['services']) and monitor['host']['origin'] in ('DOCKER_VM','DOCKER_HOST_KERNEL'))
    (case.TEMP/'monitor.json').write_text(json.dumps(monitor,ensure_ascii=False))
    case.checked('全部日志查询索引已通过增量登记',case.database("SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND INDEX_NAME IN ('ix_log_time_id','ix_log_actor_time','ix_log_module_time','ix_log_result_time','ix_log_scope_time');")=='5')
    merchant = case.api(base,'platform/merchant/create',{'userName':'merchant','realName':'发行验收商家'},token)
    merchant_token = case.login(base,'merchant',merchant['temporaryPassword'])
    case.api(base,'sys/user/password',{'password':merchant['temporaryPassword'],'newPassword':'654321'},merchant_token)
    merchant_token = case.login(base,'merchant','654321')
    employee=case.api(base,'sys/user/save',{'userName':'employee','realName':'发行验收员工','status':1,'roleIdList':[],'permissionMenuIds':[]},merchant_token)
    employee_token=case.login(base,'employee',employee['temporaryPassword'])
    case.api(base,'sys/user/password',{'password':employee['temporaryPassword'],'newPassword':'abcdef'},employee_token)
    employee_token=case.login(base,'employee','abcdef')
    archive_id=archive_checks(base,token)
    for account, credential in [('商家',merchant_token),('员工',employee_token)]:
        for path,body in [('platform/logs/management',None),('platform/logs/archives/'+archive_id,None),('platform/logs/policy',{})]:
            case.checked(account+'拒绝'+path,case.request(base,path,body,credential)[0]==403)
    case.checked('匿名归档接口拒绝',case.request(base,'platform/logs/archives/'+archive_id)[0]==401)
    try:
        with urlopen(base+'/upload/'+archive_id+'.jsonl.gz',timeout=10) as response:
            public_status=response.status
    except HTTPError as error:
        public_status=error.code
    case.checked('私有归档不在公开上传路径',public_status in (403,404))
    case.compose('stop','maintenance')
    try:
        overview=case.api(base,'platform/overview',token=token)
        monitor=case.api(base,'platform/monitor',token=token)
        case.checked('维护服务停止时总览保留独立账号统计',int(overview['merchants']['total'])==1 and overview['monitor']['status']=='UNAVAILABLE')
        case.checked('维护服务停止时JVM仍可查询',monitor['status']=='UNAVAILABLE' and monitor.get('jvm'))
    finally:
        case.compose('up','-d','--no-build','--pull','never','--wait','maintenance')
    case.checked('现有商家日志权限隔离保留',case.api(base,'sys/log/list',token=merchant_token)['records'] is not None)
    return token


def cleanup():
    """仅清理本轮随机隔离项目及其工作容器, 不操作原验收环境."""
    for worker in case.docker('ps','-aq','--filter','label=io.caratcraft.maintenance-project='+case.PROJECT).split():
        case.docker('rm','-f',worker)
    case.compose('down','--volumes','--remove-orphans')
    for tag in case.docker('image','ls','--filter','label=io.caratcraft.test.project='+case.PROJECT,'--format','{{.Repository}}:{{.Tag}}').split():
        if tag.startswith(case.PROJECT+'-'): case.docker('image','rm',tag)


def recovery_checks(base, token):
    """在独立项目中中断真实升级工作容器, 核对停写、备份拒绝及显式恢复."""
    case.database("CREATE TABLE CC_PLATFORM_TEST_SENTINEL(id INT PRIMARY KEY,marker VARCHAR(64)); INSERT INTO CC_PLATFORM_TEST_SENTINEL VALUES(1,'original');")
    maintenance_python('from pathlib import Path; Path("/uploads/recovery-test.txt").write_text("original-upload")')
    package=case.release_fixture('0.1.2',fail=True)
    job=case.upload_package(base,token,package/'package.zip')
    case.api(base,'platform/confirm',{'id':job['id']},token)
    deadline=time.monotonic()+180
    while time.monotonic()<deadline:
        current=json.loads(maintenance_python('import upgrades,json; print(json.dumps(upgrades.load_job('+repr(job['id'])+')))'))
        if current['stage']=='MIGRATING': break
        time.sleep(.3)
    else: raise TimeoutError('未进入隔离迁移中断点')
    refusal=maintenance_python('import upgrades,audit_archives;\ntry: audit_archives.run_once()\nexcept ValueError as error: print(str(error))')
    case.checked('升级真实工作进程持锁期间归档被拒绝','正在执行' in refusal)
    worker=case.PROJECT+'-upgrade-'+job['id']
    case.docker('kill',worker)
    maintenance_python('from pathlib import Path; Path("/uploads/recovery-test.txt").write_text("interrupted-upload")')
    # 只调整本轮故障注入任务的时钟, 模拟重启后超过存活宽限期.
    maintenance_python('import upgrades; j=upgrades.load_job('+repr(job['id'])+'); j["updatedAt"]="2020-01-01T00:00:00+00:00"; upgrades.atomic(upgrades.job_path(j["id"]),j); upgrades.reconcile_workers()')
    current=json.loads(maintenance_python('import upgrades,json; print(json.dumps(upgrades.load_job('+repr(job['id'])+')))'))
    case.checked('工作容器中断被标记失败且完整备份保留',current['status']=='FAILED' and current['backupComplete'])
    case.checked('中断后保持停写且业务应用未自动开放',maintenance_python('import upgrades; print((upgrades.CONTROL/"maintenance").is_file())')=='True' and not json.loads(case.docker('inspect',case.PROJECT+'-platform-admin'))[0]['State']['Running'])
    refusal=maintenance_python('import upgrades,audit_archives;\nfor action in (upgrades.assert_idle,audit_archives.run_once):\n try: action()\n except ValueError: print("REFUSED")')
    case.checked('待恢复任务阻止普通启动和日志归档',refusal.count('REFUSED')==2)
    # 维护HTTP容器重启后任务和停写标记仍来自持久卷.
    case.compose('restart','maintenance')
    case.compose('up','-d','--no-build','--pull','never','--wait','maintenance')
    case.checked('维护服务重启保留中断任务及停写状态',maintenance_python('import upgrades; print(upgrades.load_job('+repr(job['id'])+')["status"]+":"+str((upgrades.CONTROL/"maintenance").exists()))')=='FAILED:True')
    maintenance_python('import upgrades; p=upgrades.job_path('+repr(job['id'])+').parent/"backup/database.sql"; p.with_suffix(".original").write_bytes(p.read_bytes()); p.write_bytes(p.read_bytes()+b"corrupt")')
    case.compose('exec','-T','maintenance','python','/app/server.py','request-recovery',job['id'])
    deadline=time.monotonic()+60
    while time.monotonic()<deadline:
        current=json.loads(maintenance_python('import upgrades,json; print(json.dumps(upgrades.load_job('+repr(job['id'])+')))'))
        if current['status']=='FAILED': break
        time.sleep(.5)
    case.checked('备份摘要不符时显式恢复拒绝且保持停写',current['stage']=='RECOVERY_FAILED' and maintenance_python('import upgrades; print((upgrades.CONTROL/"maintenance").exists())')=='True')
    maintenance_python('import upgrades; p=upgrades.job_path('+repr(job['id'])+').parent/"backup/database.sql"; p.write_bytes(p.with_suffix(".original").read_bytes())')
    case.compose('exec','-T','maintenance','python','/app/server.py','request-recovery',job['id'])
    case.compose('run','--rm','--no-deps','--pull','never','maintenance','python','/app/server.py','wait-recovery',job['id'])
    case.checked('显式恢复真实数据库及上传内容',case.database('SELECT marker FROM CC_PLATFORM_TEST_SENTINEL WHERE id=1;')=='original' and maintenance_python('from pathlib import Path; print(Path("/uploads/recovery-test.txt").read_text())')=='original-upload')
    case.checked('恢复移除部分DDL且六服务全部健康',case.database("SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_PLATFORM_TEST_SENTINEL' AND COLUMN_NAME='failed_marker';")=='0' and all(json.loads(case.docker('inspect',case.PROJECT+'-'+name))[0]['State'].get('Health',{}).get('Status')=='healthy' for name in ('mysql','redis','platform-admin','platform-api','nginx','maintenance')))
    case.checked('已恢复旧任务禁止再次覆盖新业务数据',case.request(base,'platform/restore',{'id':job['id']},token)[0] in (400,500))


def main():
    """支持功能专项或真实旧版本升级, 结果和截图保留在临时目录."""
    started=time.monotonic()
    config,bootstrap=case.prepare()
    package=Path(sys.argv[sys.argv.index('--package')+1]).resolve() if '--package' in sys.argv else None
    if package: legacy_configuration(config)
    try:
        case.compose('up','-d','--no-build','--pull','never','--wait','--wait-timeout','240','mysql','redis','maintenance')
        case.maintenance('repair-permissions')
        maintenance_python('from pathlib import Path; import upgrades; upgrades.migrate(Path("/source"))')
        case.compose('up','-d','--no-build','--pull','never','--wait','--wait-timeout','240')
        case.maintenance('record-install')
        base='http://'+case.compose('port','nginx','80')
        token=case.login(base,'admin',bootstrap)
        case.api(base,'sys/user/password',{'password':bootstrap,'newPassword':'123456'},token)
        token=case.login(base,'admin','123456')
        if package:
            case.checked('隔离基线使用真实v0.1.0镜像',case.api(base,'platform/release',token=token)['version']=='0.1.0')
            before=case.database('CHECKSUM TABLE mall_goods,mall_product,mall_goods_gallery,CC_COMPONENT_OPTION;')
            job=case.upload_package(base,token,package)
            case.checked('真实发行包通过原0.1.0验签及格式校验',job['status']=='VALIDATED' and case.api(base,'platform/release',token=token)['version']=='0.1.0')
            case.api(base,'platform/confirm',{'id':job['id']},token)
            case.wait_job(base,token,job['id'],'SUCCEEDED')
            case.checked('真实0.1.0执行器升级到0.1.1且业务表保留',case.api(base,'platform/release',token=token)['version']=='0.1.1' and before==case.database('CHECKSUM TABLE mall_goods,mall_product,mall_goods_gallery,CC_COMPONENT_OPTION;'))
            deployment=json.loads(maintenance_python('import upgrades,json; print(json.dumps(upgrades.current_release()["deployment"]))'))
            for component, variable in [('backend','BACKEND'),('admin-ui','ADMIN_UI'),('maintenance','MAINTENANCE')]:
                os.environ['CARATCRAFT_'+variable+'_IMAGE']=deployment[component]['id']
        feature_checks(base,token)
        if '--recovery' in sys.argv: recovery_checks(base,token)
        if '--browser' in sys.argv:
            import platform_browser
            platform_browser.verify(base,token,case.TEMP,case.checked,case.login)
    except BaseException:
        for service in ('mysql','maintenance','platform-admin'):
            try:
                output=case.compose('logs','--tail','12',service)
                for secret in case.SECRETS: output=output.replace(secret,'[已隐藏]')
                print(output,flush=True)
            except Exception: pass
        raise
    finally:
        cleanup()
        result={'project':case.PROJECT,'checks':case.RESULTS,'durationSeconds':round(time.monotonic()-started,2),'package':str(package) if package else None}
        (case.TEMP/'results.json').write_text(json.dumps(result,ensure_ascii=False,indent=4))
        print('本轮实际通过'+str(len(case.RESULTS))+'项, 耗时'+str(result['durationSeconds'])+'秒, 证据='+str(case.TEMP),flush=True)


if __name__=='__main__': main()
