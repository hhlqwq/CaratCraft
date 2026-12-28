"""维护服务只开放固定认证操作, 升级工作由独立工作容器执行."""

from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import hmac
import fcntl
import json
import os
import shutil
from pathlib import Path
import sys
import threading
import time
import uuid
import zipfile
from urllib.parse import urlsplit, parse_qs

import metrics
import packages
import upgrades
import audit_archives
import operation_lock
import progress
import runtime_logs
import diagnostics
import service_keys
import resources
import retention

TOKEN = Path('/run/maintenance/token')


class Handler(BaseHTTPRequestHandler):
    """固定接口与长度限制, 不提供任意命令、路径或Docker代理."""

    def log_message(self, format, *args):
        """避免将HTTP头、令牌及上传参数写入访问日志."""
        return

    def reply(self, code, value):
        """仅输出结构化结果并禁止浏览器缓存维护信息."""
        content = json.dumps(value, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(content)))
        self.send_header('Cache-Control', 'no-store')
        self.end_headers()
        self.wfile.write(content)

    def authorized(self):
        """使用部署生成且仅后端与维护服务可读的独立令牌."""
        return TOKEN.is_file() and hmac.compare_digest(self.headers.get('Authorization', ''), 'Bearer ' + TOKEN.read_text().strip())

    def send_file(self, source, length, content_type):
        """流式返回固定类型的已授权文件, 不公开内部文件路径."""
        with source:
            self.send_response(200)
            self.send_header('Content-Type', content_type)
            self.send_header('Content-Length', str(length))
            self.send_header('Cache-Control', 'no-store')
            self.end_headers()
            shutil.copyfileobj(source, self.wfile, 1024 * 1024)

    def do_GET(self):
        """健康检查仅本容器回环免认证, 监控与任务必须认证."""
        if self.path == '/health' and self.client_address[0] == '127.0.0.1':
            self.reply(200, {'ready': True})
            return
        if self.path == '/visible-progress':
            try:
                self.reply(200, progress.read(TOKEN.read_bytes().strip(), self.headers.get('X-Progress-Ticket', '')))
            except PermissionError:
                self.reply(401, {'message': '请重新登录获取任务进度'})
            except (BrokenPipeError, ConnectionResetError):
                return
            except (OSError, ValueError):
                self.reply(503, {'message': '任务状态暂不可用'})
            return
        if not self.authorized():
            self.reply(401, {'message': '维护认证失败'})
            return
        try:
            if self.path == '/monitor':
                self.reply(200, metrics.current())
            elif self.path == '/release':
                self.reply(200, upgrades.current_release())
            elif self.path == '/backup-inventory':
                self.reply(200, resources.backup_inventory())
            elif self.path == '/resource-preview':
                self.reply(200, resources.preview(TOKEN.read_bytes().strip()))
            elif self.path == '/jobs':
                upgrades.reconcile_workers()
                self.reply(200, upgrades.jobs())
            elif urlsplit(self.path).path == '/log-status':
                params = parse_qs(urlsplit(self.path).query)
                if set(params) - {'page','size','category','month'} or any(len(items) != 1 for items in params.values()):
                    raise ValueError('日志查询参数无效')
                self.reply(200, audit_archives.status(int(params.get('page',['1'])[0]), int(params.get('size',['20'])[0]),
                    params.get('category',[None])[0], params.get('month',[None])[0]))
            elif urlsplit(self.path).path == '/runtime-logs':
                params = parse_qs(urlsplit(self.path).query)
                if set(params) - {'service', 'hours', 'level', 'keyword', 'trace', 'page'} or any(len(v) != 1 for v in params.values()):
                    raise ValueError('日志查询参数无效')
                self.reply(200, runtime_logs.query(
                    params.get('service', [None])[0], int(params.get('hours', ['24'])[0]),
                    params.get('level', [None])[0], params.get('keyword', [''])[0],
                    params.get('trace', [''])[0], int(params.get('page', ['1'])[0])))
            elif self.path.startswith('/diagnostics/'):
                source, length = diagnostics.download(self.path.removeprefix('/diagnostics/'))
                self.send_file(source, length, 'application/zip')
            elif self.path.startswith('/log-archives/'):

                identifier = self.path.removeprefix('/log-archives/')
                source, length = audit_archives.open_download(identifier)
                with source:
                    self.send_response(200)
                    self.send_header('Content-Type', 'application/gzip')
                    self.send_header('Content-Length', str(length))
                    self.send_header('Content-Disposition', 'attachment; filename="audit-' + identifier + '.jsonl.gz"')
                    self.send_header('Cache-Control', 'no-store')
                    self.end_headers()
                    shutil.copyfileobj(source, self.wfile, 1024 * 1024)
            else:
                self.reply(404, {'message': '维护操作不存在'})
        except (BrokenPipeError, ConnectionResetError):
            return
        except ValueError as error:
            self.reply(400, {'message': str(error)})
        except Exception as error:
            diagnostics.report('ERROR', 'STATE_QUERY', error, trace=self.headers.get('X-Trace-Id', ''))
            self.reply(503, {'message': '维护状态暂不可用, 请检查维护服务日志'})

    def do_POST(self):
        """包上传采用定长流式写入, 其余请求只接受有限的结构化参数."""
        if not self.authorized():
            self.reply(401, {'message': '维护认证失败'})
            return
        temporary = None
        validation = None
        upload_lock = None
        try:
            length = int(self.headers.get('Content-Length', '-1'))
            if urlsplit(self.path).path == '/packages':
                if length <= 0 or length > packages.MAX_PACKAGE:
                    raise ValueError('请选择不超过4 GiB的离线发行包')
                upgrades.assert_idle()
                upload_lock = (upgrades.STATE / 'upload.lock').open('a')
                try:
                    fcntl.flock(upload_lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
                except BlockingIOError as error:
                    raise ValueError('已有发行包正在上传或校验') from error
                task = parse_qs(urlsplit(self.path).query).get('task', [None])[0]
                if task:
                    validation = progress.Validation(task)
                    validation.report('RECEIVING', 0, length, status='UPLOADING')
                upgrades.STATE.mkdir(mode=0o700, parents=True, exist_ok=True)
                required = length + 256 * 1024**2
                available = shutil.disk_usage(upgrades.STATE).free
                if available < required:
                    raise ValueError(upgrades.space_message(required, available))
                temporary = upgrades.STATE / ('upload-' + str(uuid.uuid4()) + '.zip')
                with open(temporary, 'xb') as output:
                    remaining = length
                    while remaining:
                        block = self.rfile.read(min(1024 * 1024, remaining))
                        if not block:
                            raise ValueError('上传被中断, 请重新上传')
                        output.write(block)
                        remaining -= len(block)
                        if validation:
                            validation.report('RECEIVING', length - remaining, length, status='UPLOADING')
                result = upgrades.validate_upload(temporary, '1', task,
                    validation.report if validation else None, validation.data['events'] if validation else ())
                self.reply(200, result)
            elif self.path in ('/progress-ticket', '/diagnostics'):
                if not 0 < length <= 2048:
                    raise ValueError('维护请求大小异常')
                data = json.loads(self.rfile.read(length))
                if self.path == '/progress-ticket':
                    self.reply(200, progress.issue(TOKEN.read_bytes().strip(), data.get('id')))
                else:
                    self.reply(200, diagnostics.create(data.get('hours', 24)))
            elif self.path == '/log-policy':
                if length <= 0 or length > 4096:
                    raise ValueError('日志策略请求大小异常')
                self.reply(200, audit_archives.save_policy(json.loads(self.rfile.read(length))))
            elif self.path == '/resource-cleanup':
                if not 0 < length <= 4096:
                    raise ValueError('清理确认数据大小无效')
                self.reply(200, resources.cleanup(
                    json.loads(self.rfile.read(length)), TOKEN.read_bytes().strip()))
            elif self.path == '/backup-check':
                if not 0 < length <= 512:
                    raise ValueError('备份校验参数无效')
                self.reply(200, resources.check_backup(json.loads(self.rfile.read(length))))
            elif self.path in ('/confirm', '/restore'):
                if length < 0 or length > 512:
                    raise ValueError('维护请求格式无效')
                data = json.loads(self.rfile.read(length))
                if set(data) != {'id'}:
                    raise ValueError('维护请求参数无效')
                upgrades.start_worker(data['id'], recovery=self.path == '/restore')
                self.reply(200, {'accepted': True})
            else:
                self.reply(404, {'message': '维护操作不存在'})
        except (ValueError, KeyError, json.JSONDecodeError, zipfile.BadZipFile) as error:
            message = str(error) if type(error) is ValueError else '维护请求或发行包格式无效'
            if validation:
                validation.stop(message)
            self.reply(400, {'message': message})
        except (BrokenPipeError, ConnectionResetError):
            return
        except Exception as error:
            diagnostics.report('ERROR', 'MAINTENANCE_REQUEST', error, trace=self.headers.get('X-Trace-Id', ''))
            message = '维护操作失败, 原有备份与任务记录已保留'
            if validation:
                validation.stop(message)
            self.reply(503, {'message': message})
        finally:
            if temporary is not None:
                temporary.unlink(missing_ok=True)
            if upload_lock is not None:
                upload_lock.close()


def repair_upload_permissions():
    """只有权限不兼容时才先备份上传卷再修复UID999, 不修改证书源文件."""
    upgrades.assert_idle()
    root = upgrades.UPLOADS
    paths = [root, *root.rglob('*')]
    if any(path.is_symlink() or not (path.is_dir() or path.is_file()) for path in paths):
        raise ValueError('上传卷含链接或特殊文件, 请人工核对')
    changed = [path for path in paths if path.stat().st_uid != 999 or path.stat().st_gid != 999
               or path.stat().st_mode & 0o777 != (0o755 if path.is_dir() else 0o644)]
    if changed:
        import tarfile
        folder = upgrades.STATE / 'permission-backups'
        folder.mkdir(mode=0o700, parents=True, exist_ok=True)
        backup = folder / (str(uuid.uuid4()) + '.tar')
        with tarfile.open(backup, 'w') as archive:
            for path in paths[1:]:
                archive.add(path, arcname=str(path.relative_to(root)), recursive=False)
        for path in changed:
            os.chown(path, 999, 999)
            path.chmod(0o755 if path.is_dir() else 0o644)
        print('上传卷原权限与内容已备份, UID/GID999权限已修复', flush=True)
    else:
        print('上传卷UID/GID999权限兼容, 无需修改', flush=True)


def collect_runtime():
    """轮询六服务并清理私有临时记录, 单项失联不会停止维护HTTP."""
    while True:
        try:
            try:
                upgrades.reconcile_workers()
            except ValueError:
                # 活跃工作进程持有维护锁时留待下一轮检查.
                pass
            runtime_logs.collect(report=diagnostics.report)
            diagnostics.cleanup()
            progress.cleanup()
        except Exception as error:
            diagnostics.report('ERROR', 'COLLECT_RUNTIME', error)
        time.sleep(30)


def main():
    """内部命令供标准启动和持久升级工作容器调用, 不增加商家常规入口."""
    command = sys.argv[1] if len(sys.argv) > 1 else 'serve'
    if command in ('run-job', 'restore-job'):
        # 工作进程等待父进程交接互斥锁, 不依赖固定延迟.
        upgrades.run_job(sys.argv[2], command == 'restore-job')
    elif command == 'request-recovery':
        upgrades.start_worker(sys.argv[2], recovery=True)
        print('失败任务恢复已提交', flush=True)
    elif command == 'wait-recovery':
        import time
        deadline = time.monotonic() + 300
        previous = None
        while time.monotonic() < deadline:
            job = upgrades.load_job(sys.argv[2])
            if job['stage'] != previous:
                print('恢复实际阶段: ' + job['stage'], flush=True)
                previous = job['stage']
            if job['status'] == 'RESTORED':
                return
            if job['status'] == 'FAILED':
                raise ValueError('恢复失败, 保留停写标记与备份, 请核对任务诊断')
            time.sleep(2)
        raise ValueError('恢复仍未完成, 不会强制中断工作容器')
    elif command == 'guard':
        upgrades.reconcile_workers()
        try:
            upgrades.assert_idle()
        except ValueError as error:
            failed = [job['id'] for job in upgrades.jobs() if job.get('recoverable')]
            if failed:
                raise ValueError('维护未恢复, 请使用标准Start的 --recover-failed-task 或 -RecoverFailedTask 参数明确恢复任务 ' + failed[0]) from error
            raise
    elif command == 'backup-startup':
        upgrades.backup_startup()
    elif command == 'record-install':
        upgrades.record_install()
    elif command == 'repair-permissions':
        repair_upload_permissions()
    elif command == 'verify-installed':
        release = upgrades.current_release()
        upgrades.migrate(upgrades.job_path(release['jobId']).parent / 'package')
    elif command == 'diagnose':
        import docker_api
        for service in ('platform-admin', 'platform-api'):
            metadata = docker_api.inspect(service)
            mounts = {item['Destination']: item for item in metadata['Mounts']}
            print(service + ' 用户=' + metadata['Config']['User'] + ' 上传卷=' + str('/data/uploads' in mounts)
                  + ' Docker套接字隔离=' + str('/var/run/docker.sock' not in mounts), flush=True)
        from urllib.request import Request, urlopen
        from urllib.error import HTTPError
        for method, path, expected in (('GET', '/', 200), ('GET', '/platform-framework/', 401),
                ('GET', '/platform-framework-api/', 200),
                ('POST', '/platform-framework-api/app/index/newGoods', 200),
                ('POST', '/platform-framework-api/app/goods/count', 200),
                ('GET', '/platform-framework-api/app/customization/styles', 200)):
            try:
                with urlopen(Request('http://nginx' + path, method=method), timeout=8) as response:
                    status = response.status
                    content = response.read(1024 * 1024)
                    if '/app/' in path and json.loads(content).get('code') != 0:
                        raise ValueError('业务只读接口响应失败: ' + path)
            except HTTPError as error:
                status = error.code
            print(method + ' ' + path + ' HTTP=' + str(status), flush=True)
            if status != expected:
                raise ValueError('应用HTTP诊断未通过, 请核对代理和服务健康')
        print('维护任务=' + str(len(upgrades.jobs())) + ' 维护标记=' + str((upgrades.CONTROL / 'maintenance').exists()), flush=True)
    elif command == 'serve':
        upgrades.STATE.mkdir(mode=0o700, parents=True, exist_ok=True)
        service_keys.prepare(upgrades.DEPLOY)
        threading.Thread(target=metrics.collect_loop, daemon=True).start()
        threading.Thread(target=collect_runtime, daemon=True).start()
        threading.Thread(target=retention.schedule_loop, daemon=True).start()
        threading.Thread(target=audit_archives.schedule_loop, daemon=True).start()
        server = ThreadingHTTPServer(('0.0.0.0', 8090), Handler)
        server.timeout = 30
        server.serve_forever()
    else:
        raise ValueError('未知维护内部操作')


if __name__ == '__main__':
    try:
        if len(sys.argv) > 1 and sys.argv[1] != 'serve':
            with operation_lock.borrow(upgrades.STATE, os.environ.get('CARATCRAFT_LOCAL_OPERATION')):
                main()
        else:
            main()
    except Exception as error:
        print('维护操作停止: ' + (str(error) if isinstance(error, ValueError) else type(error).__name__), file=sys.stderr, flush=True)
        sys.exit(1)
