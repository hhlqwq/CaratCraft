"""盘点本机容量, 只清理归属明确且已失效的项目产物."""

from datetime import datetime, timedelta, timezone
import hashlib
import hmac
import json
import re
import shutil
import time
import uuid

import docker_api
import upgrades

IMAGE_ID = re.compile(r"sha256:[a-f0-9]{64}")
SOURCE_DIGEST = re.compile(r"[a-f0-9]{64}")
VERSION_LABEL = "org.opencontainers.image.version"
SOURCE_LABEL = "io.caratcraft.source-digest"
CONTAINER_ID = re.compile(r"[a-f0-9]{64}")
ARCHIVE_TAG = re.compile(r"carat-craft-(backend|admin-ui|maintenance):[0-9]+\.[0-9]+\.[0-9]+-acceptance")
RECLAIMABLE_STATES = {"SUCCEEDED", "RESTORED", "FAILED_RECOVERED"}
CACHE_MARKER = re.compile(r"(?:^|[ ;])CARATCRAFT_BUILD_CACHE=(java|admin)(?:[ ;]|$)")
CACHE_ID = re.compile(r"[a-z0-9]{12,64}")
ARCHIVE_DAYS = 3
CACHE_DAYS = 7


def file_size(path):
    """只统计固定目录下的普通文件, 不跟随符号链接."""
    if path.is_symlink() or not path.is_file():
        return 0
    return path.stat().st_size


def directory_size(path):
    """查看固定维护目录的容量, 遇到链接时跳过而非进入外部路径."""
    if not path.is_dir() or path.is_symlink():
        return 0
    return sum(file_size(child) for child in path.rglob("*"))


def deployment_images(deployment):
    """从已安装、升级和回滚记录抽出不可变的镜像 ID."""
    return {
        row["id"] for row in (deployment or {}).values()
        if isinstance(row, dict) and IMAGE_ID.fullmatch(str(row.get("id", "")))
    }


def image_tags(image):
    """统一 Docker 未标记镜像的两种返回格式."""
    return [tag for tag in image.get("RepoTags") or [] if tag != "<none>:<none>"]


def matches_historic_image(image, release, labels):
    """可删除的已验证旧发行镜像必须无其他标签、仓库引用并匹配登记指纹."""
    return (not image_tags(image) and not image.get("RepoDigests")
            and labels.get(VERSION_LABEL) == release["version"]
            and labels.get(SOURCE_LABEL) == release["sourceDigest"])


def snapshot():
    """按运行引用、回滚链、任务状态及项目归属生成当前清理候选."""
    disk_use = docker_api.request("/system/df")
    containers = docker_api.request("/containers/json?all=true")
    installed = upgrades.current_release()
    protected = deployment_images(installed.get("deployment"))
    protected.update(row.get("ImageID") for row in containers)
    history = []
    actions = []
    jobs = {}
    historic_images = {}
    for path in (upgrades.STATE / "jobs").glob("*/job.json"):
        if path.parent.is_symlink() or path.is_symlink():
            continue
        job = json.loads(path.read_text())
        if upgrades.job_path(job["id"]) != path:
            raise ValueError("升级记录归属异常, 无法安全清理")
        jobs[job["id"]] = job
        if job["status"] not in RECLAIMABLE_STATES:
            protected.update(deployment_images(job.get("original", {}).get("deployment")))
            protected.update(deployment_images(job.get("manifest", {}).get("deployment")))

    current_job = installed.get("jobId")
    original = jobs.get(current_job, {}).get("original", {})
    rollback_job = original.get("jobId")
    protected.update(deployment_images(original.get("deployment")))
    fallback_jobs = set()
    if current_job not in jobs:
        settled = sorted((job for job in jobs.values() if job["status"] in RECLAIMABLE_STATES),
                         key=lambda job: job["updatedAt"], reverse=True)
        fallback_jobs = {job["id"] for job in settled[:2]}
        for job in settled[:2]:
            protected.update(deployment_images(job.get("original", {}).get("deployment")))
            protected.update(deployment_images(job.get("manifest", {}).get("deployment")))
    oldest = datetime.now(timezone.utc) - timedelta(days=ARCHIVE_DAYS)
    for job in sorted(jobs.values(), key=lambda row: row["updatedAt"], reverse=True):
        folder = upgrades.job_path(job["id"]).parent
        package = folder / "package" / "images.tar"
        package_size = 0 if package.parent.is_symlink() else file_size(package)
        backup = folder / "backup"
        backup_size = 0 if backup.is_symlink() else sum(
            file_size(backup / name) for name in ("database.sql", "uploads.tar"))
        if job["id"] == current_job:
            protection = "当前安装版本"
        elif job["id"] == rollback_job:
            protection = "当前版本的上一可回退发行"
        elif job["id"] in fallback_jobs:
            protection = "安装记录缺少任务关联，保留最近的历史归档"
        elif job["status"] not in RECLAIMABLE_STATES:
            protection = "任务未确认结束或仍需保留恢复条件"
        elif datetime.fromisoformat(job["updatedAt"]) >= oldest:
            protection = "归档保留期内"
        else:
            protection = ""
        if protection:
            protected.update(deployment_images(job.get("manifest", {}).get("deployment")))
        elif job["status"] == "SUCCEEDED":
            # 只使用成功任务验签并实际部署过的镜像身份, 不猜测无标签镜像归属.
            for image in (job.get("manifest", {}).get("deployment") or {}).values():
                if (isinstance(image, dict) and IMAGE_ID.fullmatch(str(image.get("id", "")))
                        and SOURCE_DIGEST.fullmatch(str(image.get("sourceDigest", "")))):
                    historic_images[image["id"]] = {
                        "version": job["version"], "sourceDigest": image["sourceDigest"],
                    }
        history.append({"id": job["id"], "version": job["version"], "status": job["status"],
                        "updatedAt": job["updatedAt"], "imageArchiveBytes": package_size,
                        "backupBytes": backup_size, "backupComplete": bool(job.get("backupComplete")),
                        "rollbackVersion": job.get("original", {}).get("version"),
                        "archiveProtection": protection or ("可清理镜像归档" if package_size else "无镜像归档")})
        if package_size and not protection:
            actions.append({"kind": "archive", "id": job["id"], "bytes": package_size,
                            "label": job["version"] + " 历史升级镜像包",
                            "impact": "仅移除镜像归档文件，保留任务记录、备份及运行镜像。"})

    for row in disk_use.get("Images") or []:
        tags = image_tags(row)
        identifier = row.get("Id", "")
        if (identifier in protected or not IMAGE_ID.fullmatch(identifier)
                or row.get("Containers") != 0 or row.get("RepoDigests")):
            continue
        shared_size = row.get("SharedSize", -1)
        reclaimable = max(0, row.get("Size", 0) - shared_size) if shared_size >= 0 else 0
        release = historic_images.get(identifier)
        if release and matches_historic_image(row, release, row.get("Labels") or {}):
            actions.append({"kind": "image", "id": identifier, "release": release, "bytes": reclaimable,
                            "label": release["version"] + " 历史发行镜像",
                            "impact": "移除无容器引用的旧发行镜像，保留此次任务记录及数据库与上传备份。"})
        elif len(tags) == 1 and ARCHIVE_TAG.fullmatch(tags[0]):
            actions.append({"kind": "image", "id": identifier, "tag": tags[0], "bytes": reclaimable,
                            "label": tags[0], "impact": "移除该验收镜像，本地重用时需重新导入或构建。"})

    for row in containers:
        labels = row.get("Labels", {})
        task = labels.get("io.caratcraft.maintenance-task")
        identifier = row.get("Id", "")
        if (task in jobs and jobs[task]["status"] in RECLAIMABLE_STATES
                and labels.get("io.caratcraft.maintenance-project") == docker_api.PROJECT
                and row.get("State") in ("exited", "dead") and CONTAINER_ID.fullmatch(identifier)
                and row.get("Names") == ["/" + docker_api.PROJECT + "-upgrade-" + task]):
            actions.append({"kind": "worker", "id": identifier, "bytes": 0,
                            "label": row["Names"][0].lstrip("/"),
                            "impact": "仅移除已停止的升级工作容器，保留挂载卷。"})

    cache = disk_use.get("BuildCache") or []
    cache_candidates = cache_actions(cache)
    actions.extend(cache_candidates)
    usage = shutil.disk_usage(upgrades.STATE)
    return {
        "imageCount": len(disk_use.get("Images") or []), "imageBytes": disk_use.get("LayersSize", 0),
        "containerCount": len(containers), "cacheCount": len(cache),
        "cacheBytes": sum(max(0, row.get("Size", 0)) for row in cache),
        "cacheEligible": len(cache_candidates),
        "diskBytes": usage.total, "availableBytes": usage.free,
        "upgradeBytes": directory_size(upgrades.STATE / "jobs"),
        "startupBackupBytes": directory_size(upgrades.STATE / "startup-backups"),
        "logBytes": sum(directory_size(upgrades.STATE / name) for name in ("runtime", "logs")),
        "history": history[:100], "candidates": sorted(actions, key=lambda row: (row["kind"], row["id"]))[:24],
    }


def cache_actions(cache):
    """只认项目构建步骤的专用标记, 共享、在用、未标记和近期缓存不清理."""
    cutoff = datetime.now(timezone.utc) - timedelta(days=CACHE_DAYS)
    result = []
    for row in cache:
        identifier = row.get("ID", "")
        match = CACHE_MARKER.search(row.get("Description") or "")
        if (not match or not CACHE_ID.fullmatch(identifier) or row.get("Type") != "regular"
                or row.get("Shared") is not False or row.get("InUse") is not False
                or not (row.get("Size") or 0) > 0):
            continue
        last_use = row.get("LastUsedAt") or row.get("CreatedAt")
        try:
            if not last_use or datetime.fromisoformat(last_use.replace("Z", "+00:00")) >= cutoff:
                continue
        except (ValueError, TypeError):
            continue
        result.append({"kind": "cache", "id": identifier, "bytes": row["Size"],
                       "label": ("Java" if match[1] == "java" else "管理端") + "构建缓存",
                       "impact": "只回收该项目构建步骤的未共享缓存；下次构建可能重算。"})
    return result


def fingerprint(items, expires, secret):
    """给短期确认快照签名, 防止传入任意资源标识或篡改预览."""
    value = json.dumps([expires, items], sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    return hmac.new(secret, ("resource-cleanup:" + value).encode(), hashlib.sha256).hexdigest()


def preview(secret):
    """返回真实候选及短时确认标识, 不修改镜像、容器或持久卷."""
    result = snapshot()
    expires = int(time.time()) + 300
    result.update(expires=expires, plan=fingerprint(result["candidates"], expires, secret))
    return result


def cleanup(payload, secret):
    """锁内重算保护范围, 只执行原预览内明确勾选的操作."""
    if not isinstance(payload, dict) or set(payload) != {"expires", "plan", "selected"}:
        raise ValueError("清理确认参数无效")
    expires, plan, selected = (payload[key] for key in ("expires", "plan", "selected"))
    if (type(expires) is not int or not time.time() <= expires <= time.time() + 300
            or not isinstance(plan, str) or not re.fullmatch(r"[a-f0-9]{64}", plan)
            or not isinstance(selected, list) or not 1 <= len(selected) <= 24
            or any(not isinstance(key, str) or len(key) > 80 for key in selected)):
        raise ValueError("清理预览已过期或参数无效, 请重新读取")
    with upgrades.task_lock():
        upgrades.assert_idle()
        items = snapshot()["candidates"]
        if not hmac.compare_digest(plan, fingerprint(items, expires, secret)):
            raise ValueError("资源或保护范围已变化, 请重新预览")
        by_key = {row["kind"] + ":" + row["id"]: row for row in items}
        if not set(selected) <= by_key.keys() or len(set(selected)) != len(selected):
            raise ValueError("选择不在清理预览内")
        results = []
        for key in selected:
            row = by_key[key]
            try:
                if row["kind"] == "archive":
                    folder = upgrades.job_path(str(uuid.UUID(row["id"]))).parent
                    (folder / "package" / "images.tar").unlink()
                elif row["kind"] == "image":
                    image = docker_api.request("/images/" + row["id"] + "/json")
                    labels = image.get("Config", {}).get("Labels") or {}
                    unchanged = (matches_historic_image(image, row["release"], labels) if "release" in row
                                 else image_tags(image) == [row["tag"]] and not image.get("RepoDigests"))
                    if image["Id"] != row["id"] or not unchanged:
                        raise ValueError("镜像标签或发行归属已变化")
                    docker_api.run(["docker", "image", "rm", "--no-prune", row["id"]], timeout=20)
                elif row["kind"] == "worker":
                    docker_api.run(["docker", "container", "rm", row["id"]], timeout=20)
                elif row["kind"] == "cache":
                    docker_api.prune_build_cache(row["id"], CACHE_DAYS)
                results.append({"label": row["label"], "success": True})
            except (OSError, RuntimeError, ValueError):
                results.append({"label": row["label"], "success": False})
        return {"items": results}
