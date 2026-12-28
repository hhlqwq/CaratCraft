"""升级成功后在维护进程轮换历史发行产物, 不接收外部删除参数."""

from datetime import datetime, timedelta, timezone
import json
import shutil
import time

import diagnostics
import docker_api
import resources
import upgrades

KEEP = 3
INTERVAL = 24 * 3600
FILES = ("database.sql", "uploads.tar", "checksums.json")


def check_release(installed, jobs):
    """核实当前登记、直接前驱和健康服务, 记录不完整时整轮跳过."""
    if any(job["status"] == "FAILED" and job.get("recoverable") for job in jobs.values()):
        raise ValueError("存在待恢复升级任务")
    current = jobs[installed["jobId"]]
    previous = current["original"]
    if (installed.get("status") != "READY" or current["status"] != "SUCCEEDED"
            or current["manifest"]["deployment"] != installed["deployment"]
            or current["version"] != installed["version"]
            or upgrades.running_images() != installed["deployment"]):
        raise ValueError("当前发行与运行镜像未对应")
    for release in (installed, previous):
        deployment = release["deployment"]
        if set(deployment) != {"backend", "admin-ui", "maintenance"} or len(resources.deployment_images(deployment)) != 3:
            raise ValueError("发行镜像登记不完整")
    if previous.get("jobId"):
        prior = jobs[previous["jobId"]]
        if prior["status"] != "SUCCEEDED" or prior["manifest"]["deployment"] != previous["deployment"]:
            raise ValueError("回退记录不完整")
    elif previous.get("mode") != "SOURCE":
        raise ValueError("回退来源不明确")
    for service in docker_api.NAMES:
        data = docker_api.inspect(service)
        if data["State"].get("Health", {}).get("Status") != "healthy":
            raise ValueError("等待核心服务恢复健康")
        if service == "platform-api" and data["Image"] != installed["deployment"]["backend"]["id"]:
            raise ValueError("接口服务镜像不匹配")


def backup_candidates(jobs, current):
    """仅淘汰最近三份以外的成功升级备份, 摘要损坏、恢复相关和手动备份一律保留."""
    completed = sorted((job for job in jobs.values() if job["status"] == "SUCCEEDED"),
                       key=lambda job: (job["updatedAt"], job["id"]), reverse=True)
    protected = {current["id"], current["original"].get("jobId")}
    protected.update(job.get("original", {}).get("jobId") for job in jobs.values()
                     if job["status"] != "SUCCEEDED")
    if len(completed) <= KEEP or current["id"] != completed[0]["id"]:
        return []
    # 最新三份必须实际可校验, 不能只凭登记记录折算保留份数.
    oldest = datetime.now(timezone.utc) - timedelta(days=resources.ARCHIVE_DAYS)
    eligible = [job for job in completed[KEEP:] if job["id"] not in protected
                and not job.get("rotatedAt") and (job.get("backupComplete") or job.get("rotationStartedAt"))
                and datetime.fromisoformat(job["updatedAt"]) < oldest]
    if not eligible:
        return []
    if not all(resources.verified_backup(job["id"], "upgrade") for job in completed[:KEEP]):
        raise ValueError("近期升级备份校验失败，暂停轮换")
    result = []
    for job in eligible:
        folder = upgrades.job_path(job["id"]).parent / "backup"
        if job.get("rotationStartedAt") and not job.get("rotatedAt") and not job.get("backupComplete"):
            result.append(job)
            continue
        if (not job.get("backupComplete") or folder.is_symlink() or not folder.is_dir()
                or {p.name for p in folder.iterdir()} != set(FILES)
                or any(not resources.file_size(folder / name) or (folder / name).stat().st_nlink != 1
                       for name in FILES)):
            continue
        if resources.verified_backup(job["id"], "upgrade"):
            result.append(job)
    return result


def retire_backup(job):
    """先持久登记再逐项删除固定文件, 中断后能按原任务续清."""
    folder = upgrades.job_path(job["id"]).parent / "backup"
    if folder.is_symlink() or not folder.is_dir():
        raise ValueError("备份目录发生变化")
    if not job.get("rotationStartedAt"):
        job["rotationStartedAt"] = upgrades.timestamp()
        job["backupComplete"] = False
        upgrades.atomic(upgrades.job_path(job["id"]), job)
    for name in FILES:
        path = folder / name
        if path.is_symlink() or (path.exists() and not path.is_file()):
            raise ValueError("备份文件已变化")
        path.unlink(missing_ok=True)
    job["rotatedAt"] = upgrades.timestamp()
    upgrades.atomic(upgrades.job_path(job["id"]), job)


def run_due():
    """每次成功升级后和到期后持锁重算, 清理故障与升级结果独立."""
    installed = upgrades.current_release()
    if not installed.get("jobId") or installed.get("mode") != "OFFLINE":
        return
    record = upgrades.STATE / "retention.json"
    if record.is_symlink():
        raise ValueError("清理记录异常")
    last = json.loads(record.read_text()) if record.exists() else {}
    if last.get("jobId") == installed["jobId"] and 0 <= time.time() - last["checked"] < INTERVAL:
        return
    with upgrades.task_lock():
        upgrades.assert_idle()
        if installed != upgrades.current_release():
            return
        identifier = installed.get("jobId")
        now = time.time()
        jobs, rows = resources.snapshot(automatic=True)
        check_release(installed, jobs)
        current = jobs[identifier]
        backups = backup_candidates(jobs, current)
        check_release(installed, jobs)
        # 实际删除前复查状态, 仅按已有成功任务记录处理归档和无引用镜像.
        upgrades.assert_idle()
        rows = [row for row in rows if (row["kind"] == "image" and "release" in row)
                or (row["kind"] == "archive" and jobs[row["id"]]["status"] == "SUCCEEDED")]
        before = shutil.disk_usage(upgrades.STATE).free
        result = resources.execute_candidates(rows)
        removed = []
        for job in backups:
            retire_backup(job)
            removed.append(job["id"])
        summary = {"jobId": identifier, "checked": now, "counts": result["counts"],
                   "reportedBytes": result["reportedBytes"], "backupIds": removed,
                   "items": result["items"], "diskChangeBytes": shutil.disk_usage(upgrades.STATE).free - before}
        upgrades.atomic(record, summary)
        print("CC_MAINT INFO RETENTION", identifier, result["counts"], "backups", len(removed), flush=True)


def schedule_loop():
    """独立于请求和升级工作进程, 锁忙时等待下一轮, 避免拖慢健康检测."""
    while True:
        try:
            run_due()
        except ValueError as error:
            diagnostics.report("WARN", "RETENTION_DEFERRED", error)
            time.sleep(240)
        except Exception as error:
            diagnostics.report("ERROR", "RETENTION", error, persist=True)
        time.sleep(60)
