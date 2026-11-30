"""使用独立Compose、测试签名与回环端口验证新版平台诊断和升级通道."""

from concurrent.futures import ThreadPoolExecutor
import importlib.util
import io
import json
import os
from pathlib import Path
import re
import sys
import time
from urllib.error import HTTPError
from urllib.request import Request, urlopen
import zipfile

spec = importlib.util.spec_from_file_location('case', Path(__file__).with_name('test-platform-console.py'))
case = importlib.util.module_from_spec(spec)
spec.loader.exec_module(case)

TAG = os.environ.get('CARATCRAFT_TEST_012_TAG', 'local')
IMAGES = {'backend': 'caratcraft-platform-test-012-backend:' + TAG,
          'admin-ui': 'caratcraft-platform-test-012-ui:' + TAG,
          'maintenance': 'caratcraft-platform-test-012-maintenance:' + TAG}
SERVICES = {'backend': 'platform-admin', 'admin-ui': 'nginx', 'maintenance': 'maintenance'}
VARIABLES = {'backend': 'BACKEND', 'admin-ui': 'ADMIN_UI', 'maintenance': 'MAINTENANCE'}


def get(base, path, cookie='', extra=None):
    """访问同源入口并返回状态、响应头和原始正文."""
    headers = {'Cookie': cookie, **(extra or {})}
    try:
        with urlopen(Request(base + path, headers=headers), timeout=12) as response:
            return response.status, response.headers, response.read()
    except HTTPError as error:
        return error.code, error.headers, error.read()


def images_set(images):
    """只变更本测试进程的隔离Compose镜像变量."""
    for key, value in images.items():
        os.environ['CARATCRAFT_' + VARIABLES[key] + '_IMAGE'] = value


def refresh_images():
    """使用已完成隔离升级的不可变镜像ID, 避免重启测试时恢复旧版."""
    data = json.loads(case.compose('exec', '-T', 'maintenance', 'cat', '/state/installed.json'))
    images_set({key: value['id'] for key, value in data['deployment'].items()})


def ticket(base, token):
    """只从正常超管接口获得任务编号和受限Cookie."""
    status, headers, body = case.request(base, 'platform/progress-ticket', {}, token)
    raw = next((value for value in headers.get_all('Set-Cookie', [])
                if value.startswith('cc_progress=')), '')
    if not raw or status != 200:
        print('签发进度凭证诊断 HTTP=' + str(status) + ', code=' + str(json.loads(body).get('code'))
              + ', cookieNames=' + ','.join(header.split('=', 1)[0] for header in headers.get_all('Set-Cookie', [])),flush=True)
    case.checked('凭证仅通过HttpOnly任务Cookie下发',
                 status == 200 and 'HttpOnly' in raw and 'Path=/maintenance-progress/status' in raw
                 and 'SameSite=Strict' in raw and 'ticket' not in json.loads(body)['data'])
    return json.loads(body)['data']['id'], raw.split(';', 1)[0]


def diagnostics(base, token):
    """验证Nginx与Java请求编号、超管权限、客户端过滤及诊断压缩包."""
    denied = case.request(base, 'platform/runtime-logs')
    case.checked('匿名运行日志拒绝且返回追踪编号',
                 denied[0] == 401 and re.fullmatch('[a-f0-9]{32}', denied[1]['X-Trace-Id']))
    probe = 'do-not-collect-customer-input'
    status, headers, body = get(base, '/platform-framework/platform/runtime-logs?hours=9000',
                                extra={'token': token, 'X-Trace-Id': 'f'*32})
    trace = headers['X-Trace-Id']
    case.checked('外部追踪编号被代理覆盖, Java异常正文与响应头一致',
                 status == 400 and trace != 'f'*32 and json.loads(body)['traceId'] == trace)
    web = {'kind':'js-error','trace':trace,'route':'platform','version':'0.1.2','environment':'web','secret':probe}
    case.api(base, 'client-diagnostic', web, token)
    case.checked('非法客户端路由被拒绝', case.request(base, 'client-diagnostic', {**web,'route':probe}, token)[0]==400)
    try:
        with urlopen(Request(base+'/platform-framework-api/app/client-diagnostic', data=b'{}',
                             headers={'Content-Type':'application/json'}), timeout=10) as response:
            mini_status = response.status
    except HTTPError as error:
        mini_status = error.code
    case.checked('未登录小程序不能上报异常',mini_status==401)
    merchant = case.api(base,'platform/merchant/create',{'userName':'merchant','realName':'维护隔离验收'},token)
    merchant_token = case.login(base,'merchant',merchant['temporaryPassword'])
    case.api(base,'sys/user/password',{'password':merchant['temporaryPassword'],'newPassword':'654321'},merchant_token)
    merchant_token = case.login(base,'merchant','654321')
    for path, payload in [('platform/runtime-logs',None),('platform/diagnostics',{'hours':24}),('platform/progress-ticket',{})]:
        case.checked('商家禁止 '+path, case.request(base,path,payload,merchant_token)[0]==403)
    code = 'import runtime_logs; print(runtime_logs.collect())'
    case.compose('exec','-T','maintenance','python','-c',code)
    case.compose('exec','-T','maintenance','python','-c',code)
    logs = case.api(base,'platform/runtime-logs?service=web&trace='+trace,token=token)['records']
    case.checked('客户端与请求追踪可对应且重复采集去重', len(logs)==1 and probe not in json.dumps(logs))
    nginx = case.api(base,'platform/runtime-logs?service=nginx&trace='+trace,token=token)['records']
    case.checked('Nginx访问记录可用同一追踪编号查询',len(nginx)==1 and nginx[0]['detail']['status']==400)
    export = case.api(base,'platform/diagnostics',{'hours':24},token)
    route = 'platform/diagnostics/'+export['id']
    case.checked('商家不能直接下载诊断包',case.request(base,route,token=merchant_token)[0]==403)
    status, headers, payload = case.request(base,route,token=token)
    case.checked('唯一超管可下载私有ZIP', status==200 and headers['Content-Type'].startswith('application/zip'))
    with zipfile.ZipFile(io.BytesIO(payload)) as archive:
        files = set(archive.namelist())
        manifest = json.loads(archive.read('manifest.json'))
        case.checked('诊断包白名单仅含资源、状态和脱敏日志',
                     files==set(manifest['files']) and len(files)==10 and not any(
                         secret.encode() in archive.read(name) for name in files
                         for secret in [probe, token, merchant_token]))
    return trace


def run():
    """从实际v0.1.1执行器升级, 再从v0.1.2验证独立进度及重连."""
    config, bootstrap = case.prepare()
    signing_key = case.TEMP / 'fixture-private.pem'
    public_key = case.TEMP / 'fixture-public.pem'
    case.docker('run','--rm','--network','none','-v',str(case.TEMP)+':/fixture',IMAGES['maintenance'],
                'sh','-ec','umask 077; openssl genpkey -algorithm Ed25519 -out /fixture/fixture-private.pem; openssl pkey -in /fixture/fixture-private.pem -pubout -out /fixture/fixture-public.pem')
    config['services']['maintenance']['volumes'].append(
        {'type':'bind','source':str(public_key),'target':'/app/trust/release.pem','read_only':True})
    (case.TEMP/'docker-compose.yml').write_text(json.dumps(config))
    legacy = {}
    for component, service in SERVICES.items():
        live = json.loads(case.docker('inspect', 'platform-'+service if service != 'platform-admin' else service))[0]
        if live['Config']['Labels'].get('org.opencontainers.image.version') != '0.1.1':
            raise RuntimeError('未找到保留的v0.1.1镜像')
        legacy[component] = live['Image']
    from_source = '--from-source' in sys.argv
    images_set(IMAGES if from_source else legacy)
    try:
        case.compose('up','-d','--no-build','--pull','never','--wait','--wait-timeout','150','mysql','redis','maintenance')
        case.maintenance('repair-permissions')
        case.compose('exec','-T','maintenance','python','-c','from pathlib import Path; import upgrades; upgrades.migrate(Path("/source"))')
        case.database("CREATE TABLE CC_PLATFORM_TEST_SENTINEL(id INT PRIMARY KEY, marker VARCHAR(64)); INSERT INTO CC_PLATFORM_TEST_SENTINEL VALUES(1,'retained');")
        case.compose('up','-d','--no-build','--pull','never','--wait','--wait-timeout','150')
        case.maintenance('record-install')
        base = 'http://' + case.compose('port','nginx','80')
        token = case.login(base,'admin',bootstrap)
        case.api(base,'sys/user/password',{'password':bootstrap,'newPassword':'123456'},token)
        token = case.login(base,'admin','123456')
        first = None
        if not from_source:
            first = case.release_fixture('0.1.2', images=IMAGES, signing_key=signing_key)
            job = case.upload_package(base,token,first/'package.zip')
            case.checked('原v0.1.1执行器通过隔离包验签与部署契约校验',job['status']=='VALIDATED')
            case.api(base,'platform/confirm',{'id':job['id']},token)
            case.wait_job(base,token,job['id'],'SUCCEEDED')
            refresh_images()
            case.checked('实际升级至v0.1.2并保留测试业务数据',
                         case.api(base,'platform/release',token=token)['version']=='0.1.2'
                         and case.database('SELECT marker FROM CC_PLATFORM_TEST_SENTINEL WHERE id=1;')=='retained')
            (first/'package.zip').unlink()
        trace = diagnostics(base,token)
        task, cookie = ticket(base,token)
        path = '/maintenance-progress/status'
        case.checked('匿名和篡改进度凭证拒绝',get(base,path)[0]==401 and get(base,path,cookie+'a')[0]==401)
        case.checked('独立页可直接打开',b'CaratCraft' in get(base,'/maintenance-progress')[2])
        second = case.release_fixture('0.1.3', previous=first, images=IMAGES, signing_key=signing_key, delay=18)
        with ThreadPoolExecutor(max_workers=1) as workers:
            future = workers.submit(case.upload_package,base,token,second/'package.zip',task)
            while not future.done():
                get(base,path,cookie)
                time.sleep(.4)
            job = future.result()
        (second/'package.zip').unlink()
        data = json.loads(get(base,path,cookie)[2])
        case.checked('独立查询保留签名、完整性、架构和契约实际阶段',
                     task==job['id']==data['id'] and {'CHECK_SIGNATURE','CHECK_INTEGRITY','CHECK_ARCHITECTURE','CHECK_CONTRACT'}
                     <= {event['stage'] for event in data['events']} and 'manifest' not in data and 'original' not in data)
        case.api(base,'platform/confirm',{'id':task},token)
        deadline = time.monotonic()+100
        while time.monotonic()<deadline:
            status,_,body=get(base,path,cookie)
            if status==200 and json.loads(body).get('stage')=='MIGRATING':
                break
            time.sleep(.4)
        else:
            raise TimeoutError('任务未进入隔离迁移窗口')
        case.checked('Java停机期间旧Nginx仍提供真实迁移进度',
                     get(base,'/platform-framework/platform/jobs',extra={'token':token})[0]==502)
        case.compose('restart','maintenance')
        deadline=time.monotonic()+120
        while time.monotonic()<deadline:
            try:
                status,_,body=get(base,path,cookie)
            except OSError:
                time.sleep(1)
                continue
            if status==200 and json.loads(body).get('status') in ('SUCCEEDED','FAILED','FAILED_RECOVERED'):
                break
            time.sleep(1)
        data=json.loads(body)
        case.checked('维护服务重启及代理替换后, 原凭证恢复查询并看到真实升级成功',
                     status==200 and data['status']=='SUCCEEDED' and
                     {'BACKING_UP','BACKING_UP_UPLOADS','DEPLOYING','STARTING_SERVICES','VERIFYING'}
                     <= {event['stage'] for event in data['events']})
        refresh_images()
        case.checked('替换容器后仍可按原Trace ID查询运行日志',
                     bool(case.api(base,'platform/runtime-logs?service=web&trace='+trace,token=token)['records']))
        case.checked('已完成任务不能重复确认',case.request(base,'platform/confirm',{'id':task},token)[0] in (400,500))
    finally:
        case.compose('down','--volumes','--remove-orphans')
        signing_key.unlink(missing_ok=True)
        for package in case.TEMP.glob('release-*/package.zip'):
            package.unlink()
        for tag in case.docker('image','ls','--filter','label=io.caratcraft.test.project='+case.PROJECT,
                               '--format','{{.Repository}}:{{.Tag}}').split():
            if tag.startswith(case.PROJECT+'-'):
                case.docker('image','rm',tag)
        print('隔离环境 '+case.PROJECT+'，通过 '+str(len(case.RESULTS))+' 项',flush=True)


if __name__ == '__main__':
    run()
