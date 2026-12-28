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
import packages
import upgrades

IMAGE_ID = re.compile(r"sha256:[a-f0-9]{64}")
SOURCE_DIGEST = re.compile(r"[a-f0-9]{64}")
VERSION_LABEL = "org.opencontainers.image.version"
SOURCE_LABEL = "io.caratcraft.source-digest"
CONTAINER_ID = re.compile(r"[a-f0-9]{64}")
ARCHIVE_TAG = re.compile(r"carat-craft-(backend|admin-ui|maintenance):[0-9]+\.[0-9]+\.[0-9]+-acceptance")
RECLAIMABLE_STATES = {"SUCCEEDED", "RESTORED", "FAILED_RECOVERED"}
CACHE_MARKER = re.compile(
    r"\bCARATCRAFT_BUILD_CACHE=(?:(java)\s+mvn\s+-B\s+-s\s+/workspace/maven-settings\.xml"
    r"\s+-Pdev\s+-pl\s+platform-admin,platform-api\s+-am\s+package\s+-Dmaven\.test\.skip=true"
    r"|(admin)\s+pnpm\s+install\s+--store-dir=/pnpm/store\s+"
    r"--registry=https://registry\.npmmirror\.com\s+--frozen-lockfile\s+--ignore-scripts"
    r"|(admin-vite)\s+pnpm\s+run\s+build)"
    r"(?=[\s\"']*$)"
)
CACHE_ID = re.compile(r"[a-z0-9]{12,64}")
ARCHIVE_DAYS = 3
CACHE_TARGET_BYTES = 8 * 1024 ** 3
LOCAL_SERVICES = {"platform-admin": "业务后端", "nginx": "管理端", "maintenance": "维护服务"}
TEST_TAG = re.compile(r"caratcraft-(?:v014-(?:(?:http|platform)-(?:backend|ui)|wechat-backend|platform-maintenance):temp"
                      r"|v015-pilot-(?:backend|ui):isolated)")
LEGACY_JAVA = re.compile(r"mount / from exec /bin/sh -c mvn (?:-o )?-B -s /workspace/maven-settings\.xml "
                         r"-Pdev -pl platform-admin,platform-api -am package -Dmaven\.test\.skip=true")
JAVA_INPUTS = ["COPY deploy/maven-settings.xml /workspace/maven-settings.xml"] + [
    f"COPY backend/platform-{part}/src/main platform-{part}/src/main"
    for part in ("api", "admin", "biz", "common")
]
JAVA_OUTPUTS = (
    "COPY deploy/HealthCheck.java /workspace/healthcheck/HealthCheck.java",
    "mount / from exec /bin/sh -c javac -d /workspace/healthcheck /workspace/healthcheck/HealthCheck.java",
)
RUNTIME_COPIES = (
    "COPY --from=builder --chown=caratcraft:caratcraft /workspace/backend/platform-admin/target/platform-admin.jar /app/platform-admin.jar",
    "COPY --from=builder --chown=caratcraft:caratcraft /workspace/backend/platform-api/target/platform-api.jar /app/platform-api.jar",
    "COPY --chown=caratcraft:caratcraft legal/ /app/legal/",
    "COPY --from=builder --chown=caratcraft:caratcraft /workspace/healthcheck/HealthCheck.class /app/healthcheck/HealthCheck.class",
    "COPY release.json /app/release.json",
)
RUNTIME_USERS = {
    "mount / from exec /bin/sh -c groupadd --system " + group + "caratcraft && useradd --system "
    + user + "--gid caratcraft --home-dir /app caratcraft && mkdir -p /data/uploads "
    "&& chown -R caratcraft:caratcraft /app /data/uploads"
    for group, user in (("", ""), ("--gid 999 ", "--uid 999 "))
}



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


def backup_info(job, folder):
    """只读取已登记备份大小, 不跟随链接, 摘要核验仍由专门入口完成."""
    backup = folder / "backup"
    database = 0 if backup.is_symlink() else file_size(backup / "database.sql")
    uploads = 0 if backup.is_symlink() else file_size(backup / "uploads.tar")
    complete = (database > 0 and uploads > 0 and bool(job.get("backupComplete"))
                and 0 < file_size(backup / "checksums.json") <= 4096)
    return {"databaseBackupBytes": database, "uploadsBackupBytes": uploads,
            "backupBytes": database + uploads, "backupComplete": complete}


def backup_inventory():
    """独立查询备份记录, 不需要访问 Docker 或盘点镜像及缓存."""
    history = []
    for path in (upgrades.STATE / "jobs").glob("*/job.json"):
        if path.parent.is_symlink() or path.is_symlink():
            continue
        job = json.loads(path.read_text())
        if upgrades.job_path(job["id"]) != path:
            raise ValueError("备份任务归属异常")
        info = backup_info(job, path.parent)
        if info["backupBytes"] or job.get("backupComplete") or job.get("rotatedAt"):
            history.append({"id": job["id"], "version": job["version"],
                            "updatedAt": job["updatedAt"], "backupRegistered": True, "rotatedAt": job.get("rotatedAt"), **info})
    history.sort(key=lambda row: row["updatedAt"], reverse=True)
    return {"history": history, "startupBackups": startup_backups()}


def local_build(labels, tags):
    """只认可本部署的完整构建标签或明确登记过的隔离镜像, 不凭版本或名称前缀认领."""
    digest = labels.get(SOURCE_LABEL, "")
    revision = labels.get("org.opencontainers.image.revision", "")
    project = labels.get("com.docker.compose.project")
    service = labels.get("com.docker.compose.service")
    if (not tags and project == docker_api.PROJECT and service in LOCAL_SERVICES
            and SOURCE_DIGEST.fullmatch(digest) and re.fullmatch(r"[0-9a-f]{40}", revision)):
        return {"project": project, "service": service, "digest": digest, "revision": revision}
    if (docker_api.PROJECT == "platform-wxshop" and not project and len(tags) == 1
            and TEST_TAG.fullmatch(tags[0]) and digest == "workspace" and revision == "archive"
            and labels.get(VERSION_LABEL) in ("0.1.3", "0.1.4")):
        return {"tag": tags[0], "revision": revision, "digest": digest}
    return None


def protect(groups, reason, size, until=None):
    """汇总被保护的资源, 时间已知时记录最早的下一次复查时间."""
    bucket = groups.setdefault(reason, {"count": 0, "bytes": 0})
    bucket["count"] += 1
    bucket["bytes"] += size
    if until:
        value = until.astimezone(timezone.utc).isoformat()
        bucket["nextCheck"] = min(bucket.get("nextCheck", value), value)


def archived_build(identifier, labels, tags):
    """只认领早期无标签本地镜像, 逐条核对固定构建历史, 不接收外部镜像名称."""
    version = labels.get(VERSION_LABEL)
    if (docker_api.PROJECT != "platform-wxshop" or tags or not IMAGE_ID.fullmatch(identifier)
            or version not in {"0.1.0", "0.1.3", "0.1.4", "0.1.8"} or labels.get(SOURCE_LABEL) != "workspace"
            or labels.get("org.opencontainers.image.revision") != "archive" or "com.docker.compose.project" in labels):
        return None
    try:
        history = docker_api.request("/images/" + identifier + "/history")
    except (OSError, RuntimeError, ValueError):
        return None
    if not isinstance(history, list) or not all(isinstance(step, dict) for step in history):
        return None
    steps = [step.get("CreatedBy") for step in history]
    backend = [step.replace("--from=builder ", "") + " # buildkit" for step in RUNTIME_COPIES]
    admin = [
        "COPY release.json /usr/share/nginx/html/release.json # buildkit", "EXPOSE [80/tcp]",
        "COPY legal/ /usr/share/nginx/html/legal/ # buildkit",
        "COPY apps/miniapp/static/images/ /usr/share/nginx/html/static/images/ # buildkit",
        "COPY /workspace/dist/ /usr/share/nginx/html/ # buildkit",
        "COPY deploy/nginx/default.conf /etc/nginx/conf.d/default.conf # buildkit",
    ]
    marker = "LABEL org.opencontainers.image.revision=archive io.caratcraft.source-digest=workspace"
    prefix = [backend[4], "EXPOSE [8080/tcp 8081/tcp]", "USER caratcraft", *reversed(backend[:4])]
    if steps[:7] == prefix and steps[8:10] == ["WORKDIR /app", marker]:
        service = "platform-admin"
    elif steps[:7] == [*admin, marker]:
        service = "nginx"
    else:
        return None
    return {"service": service, "version": version, "revision": "archive", "digest": "workspace"}


def image_actions(images, protected, historic_images, installed):
    """以镜像 ID 为准排除运行和回退引用, 区分旧发行与本机构建残留."""
    actions, reasons = [], {}
    now = datetime.now(timezone.utc)
    for row in images:
        tags = image_tags(row)
        identifier = row.get("Id", "")
        shared_size = row.get("SharedSize", -1)
        size = max(0, row.get("Size", 0) - shared_size) if shared_size >= 0 else 0
        release = historic_images.get(identifier)
        labels = row.get("Labels") or {}
        local = local_build(labels, tags)
        if row.get("Containers") != 0:
            protect(reasons, "container", size)
        elif identifier in protected:
            protect(reasons, "protected", size)
        elif not IMAGE_ID.fullmatch(identifier) or row.get("RepoDigests"):
            protect(reasons, "external", size)
        elif release and matches_historic_image(row, release, labels):
            actions.append({"kind": "image", "id": identifier, "release": release, "bytes": size,
                            "label": release["version"] + " 历史发行镜像",
                            "impact": "保留任务记录、数据库与上传备份。"})
        elif len(tags) == 1 and ARCHIVE_TAG.fullmatch(tags[0]):
            actions.append({"kind": "image", "id": identifier, "tag": tags[0], "bytes": size,
                            "label": tags[0], "impact": "本地重用时需重新导入或构建。"})
        elif installed and not release and type(row.get("Created")) is int and row["Created"] > 0:
            local = local or archived_build(identifier, labels, tags)
            if not local:
                protect(reasons, "unknown", size)
                continue
            created = datetime.fromtimestamp(row["Created"], timezone.utc)
            if created > now:
                protect(reasons, "invalidTime", size)
                continue
            name = LOCAL_SERVICES.get(local.get("service"), "隔离验证")
            evidence = ("旧版本地构建标记和完整复制步骤一致" if "version" in local
                        else local.get("tag") or "已核对本项目、服务、源码摘要与提交标记")
            actions.append({"kind": "image", "id": identifier, "build": local, "bytes": size,
                            "label": f"{name} {local.get('version', '')} · {created.date()}",
                            "protection": evidence,
                            "impact": "闲置构建镜像，复用时需要重新构建。"})
        else:
            protect(reasons, "unknown", size)
    return actions, reasons


def snapshot(*, automatic=False):
    """自动轮换与人工盘点共用保护规则, 自动路径不枚举构建缓存候选."""
    disk_use = docker_api.request("/system/df")
    containers = docker_api.request("/containers/json?all=true")
    installed = upgrades.current_release()
    protected = deployment_images(installed.get("deployment"))
    protected.update(row.get("ImageID") for row in containers)
    history = []
    actions = []
    jobs = {}
    historic_images = {}
    if automatic and (upgrades.STATE / "jobs").is_symlink():
        raise ValueError("升级目录不允许链接")
    for path in (upgrades.STATE / "jobs").glob("*/job.json"):
        if path.parent.is_symlink() or path.is_symlink():
            if automatic:
                raise ValueError("升级目录存在链接")
            continue
        job = json.loads(path.read_text())
        if upgrades.job_path(job["id"]) != path:
            raise ValueError("升级记录归属异常, 无法安全清理")
        jobs[job["id"]] = job
        if job["status"] not in RECLAIMABLE_STATES or (automatic and job["status"] != "SUCCEEDED"):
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
        backup = backup_info(job, folder)
        review_at = None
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
            review_at = (datetime.fromisoformat(job["updatedAt"]) + timedelta(days=ARCHIVE_DAYS)).isoformat()
        else:
            protection = ""
        if automatic and job["status"] != "SUCCEEDED":
            protection = "自动清理仅处理成功发行"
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
                        **backup,
                        "rollbackVersion": job.get("original", {}).get("version"),
                        "reviewAt": review_at, "archiveProtection": protection or ("可清理镜像归档" if package_size else "无镜像归档")})
        if package_size and not protection:
            actions.append({"kind": "archive", "id": job["id"], "bytes": package_size,
                            "label": job["version"] + " 历史升级镜像包",
                            "impact": "仅移除镜像归档文件，保留任务记录、备份及运行镜像。"})

    # 自动清理只核对有已验签发行记录的镜像, 不检查本机开发构建历史.
    images = disk_use.get("Images") or []
    if automatic:
        images = [image for image in images if image.get("Id") in historic_images]
    image_candidates, image_protection = image_actions(
        images, protected, historic_images,
        bool(deployment_images(installed.get("deployment")) and current_job in jobs))
    actions.extend(image_candidates)

    if automatic:
        return jobs, [row for row in actions if row["kind"] == "archive" or "release" in row]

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
    cache_candidates, cache_protection = cache_actions(cache)
    actions.extend(cache_candidates)
    usage = shutil.disk_usage(upgrades.STATE)
    candidate_counts = {kind: sum(row["kind"] == kind for row in actions) for kind in ("archive", "image", "cache", "worker")}
    candidates = []
    for kind in candidate_counts:
        candidates.extend(sorted((row for row in actions if row["kind"] == kind),
                                 key=lambda row: (-row["bytes"], row["id"])))
    report = upgrades.STATE / "retention.json"
    retention = None
    if report.is_file() and not report.is_symlink():
        try:
            last = json.loads(report.read_text())
            retention = {"checked": last["checked"], "counts": last["counts"],
                         "backups": len(last["backupIds"])}
        except (OSError, KeyError, ValueError, TypeError):
            pass
    return {
        "retention": retention,
        "imageCount": len(disk_use.get("Images") or []), "imageBytes": disk_use.get("LayersSize", 0),
        "containerCount": len(containers), "cacheCount": len(cache),
        "cacheBytes": sum(max(0, row.get("Size", 0)) for row in cache),
        "imageProtection": image_protection,
        "cacheTargetBytes": CACHE_TARGET_BYTES,
        "cacheEligible": len(cache_candidates),
        "cacheProtection": cache_protection,
        "diskBytes": usage.total, "availableBytes": usage.free,
        "upgradeBytes": directory_size(upgrades.STATE / "jobs"),
        "startupBackupBytes": directory_size(upgrades.STATE / "startup-backups"),
        "startupBackups": startup_backups(),
        "logBytes": sum(directory_size(upgrades.STATE / name) for name in ("runtime", "logs")),
        "history": history[:100], "candidates": candidates, "candidateCounts": candidate_counts,
    }


def startup_backups():
    """盘点固定目录的启动备份元数据, 不向浏览器返回路径或备份内容."""
    root = upgrades.STATE / "startup-backups"
    if not root.is_dir() or root.is_symlink():
        return []
    result = []
    for entry in sorted(root.iterdir(), key=lambda item: item.name, reverse=True)[:100]:
        if entry.is_symlink() or not entry.is_dir():
            continue
        size = file_size(entry / "database.sql")
        checksum = entry / "checksums.json"
        result.append({"id": entry.name, "time": datetime.fromtimestamp(entry.stat().st_mtime, timezone.utc).isoformat(),
                       "databaseBackupBytes": size,
                       "backupComplete": size > 0 and 0 < file_size(checksum) <= 4096})
    return result


def check_backup(payload):
    """只读校验已登记备份, 不返回文件路径、数据内容或摘要原文."""
    if not isinstance(payload, dict) or set(payload) != {"id", "kind"}:
        raise ValueError("备份检查参数无效")
    identifier, kind = payload["id"], payload["kind"]
    if not isinstance(identifier, str):
        raise ValueError("备份编号无效")
    with upgrades.task_lock():
        return {"valid": verified_backup(identifier, kind)}


def verified_backup(identifier, kind):
    """在已持有的维护锁内复用同一份文件归属与摘要校验."""
    if kind == "upgrade":
        task = upgrades.job_path(identifier)
        root = upgrades.STATE / "jobs"
        if root.is_symlink() or task.parent.is_symlink() or task.is_symlink() or not task.is_file():
            raise ValueError("升级备份记录不存在")
        if not upgrades.load_job(identifier).get("backupComplete"):
            return False
        directory = task.parent / "backup"
        names = ("database.sql", "uploads.tar")
    elif kind == "startup" and re.fullmatch(r"[0-9T+Z.\-]{19,34}-[0-9a-f]{8}", identifier):
        root = upgrades.STATE / "startup-backups"
        if root.is_symlink():
            raise ValueError("结构迁移备份记录异常")
        directory = root / identifier
        names = ("database.sql",)
    else:
        raise ValueError("备份编号或类别无效")
    checksums = directory / "checksums.json"
    if directory.is_symlink() or not 0 < file_size(checksums) <= 4096:
        return False
    try:
        records = json.loads(checksums.read_text())
    except (UnicodeError, ValueError):
        return False
    valid = isinstance(records, dict) and records.keys() == set(names) and all(
        file_size(directory / name) > 0 and packages.digest(directory / name) == records[name]
        for name in names
    )
    return valid


def cache_parents(row):
    """部分 Docker 版本返回带前导空格的 Parents 字段."""
    return row.get("Parents") or row.get(" Parents") or ([row["Parent"]] if row.get("Parent") else [])


def build_step(row):
    """仅去除构建阶段序号, 保留完整命令和路径进行比对."""
    return re.sub(r"^\[builder\s+\d+/\d+\] ", "", row.get("Description") or "")


def legacy_java(row, by_id):
    """核验旧版编译命令和连续五层输入, 单独命中 Maven 命令不足以确认归属."""
    if not LEGACY_JAVA.fullmatch(build_step(row)) or docker_api.PROJECT != "platform-wxshop":
        return False
    for expected in JAVA_INPUTS:
        links = cache_parents(row)
        if len(links) != 1:
            return False
        row = by_id.get(links[0], {})
        if row.get("Type") != "regular" or build_step(row) != expected:
            return False
    return True


def cache_last_used(row):
    """缺少可比较时间时不允许回收."""
    try:
        last = row.get("LastUsedAt") or row.get("CreatedAt")
        used = datetime.fromisoformat(last.replace("Z", "+00:00"))
        if used.tzinfo and used.year > 1970:
            return used.astimezone(timezone.utc)
    except (ValueError, TypeError, AttributeError, OverflowError):
        pass
    return None


def private_record(row):
    """构建组的每一步都必须能通过同一组独占性检查."""
    return (row.get("Type") == "regular" and row.get("Shared") is False
            and row.get("InUse") is False and CACHE_ID.fullmatch(row.get("ID", "")))


def cache_group(root, children, java):
    """只合并线性的项目健康检查步骤, 遇到分支或未知引用时保护整组."""
    group = [root]
    while children.get(group[-1]["ID"]):
        linked = children[group[-1]["ID"]]
        if not java or len(linked) != 1 or len(group) > len(JAVA_OUTPUTS):
            return None
        child = linked[0]
        if (not private_record(child) or len(cache_parents(child)) != 1
                or build_step(child) != JAVA_OUTPUTS[len(group) - 1]):
            return None
        group.append(child)
    return group


def runtime_group(root, by_id, children):
    """核对本项目运行用户和连续的双服务复制步骤, 不移除父层或不明分支."""
    if docker_api.PROJECT != "platform-wxshop":
        return None
    parents = cache_parents(root)
    if len(parents) != 1:
        return None
    parent = by_id.get(parents[0], {})
    if " ".join(build_step(parent).split()) not in RUNTIME_USERS:
        return None
    group = []
    step = root
    count = 7 if build_step(root).startswith("[stage-1 4/7]") else 8
    for index, command in enumerate(RUNTIME_COPIES[:count - 3], start=4):
        if (not private_record(step) or len(cache_parents(step)) != 1
                or " ".join(build_step(step).split()) != f"[stage-1 {index}/{count}] {command}"):
            return None
        group.append(step)
        linked = children.get(step["ID"], [])
        if index == count:
            return None if linked else group
        # 旧任务的发行清单层可能已单独回收, 双服务、协议和健康检查四步仍须全部吻合.
        if index == 7 and not linked:
            return group
        if len(linked) != 1:
            return None
        step = linked[0]
    return None


def cache_actions(cache):
    """识别可精确选择的私有构建组, 每个缓存只计入一个分类."""
    now = datetime.now(timezone.utc)
    by_id = {row["ID"]: row for row in cache if row.get("ID")}
    children = {}
    for row in cache:
        for parent in cache_parents(row):
            children.setdefault(parent, []).append(row)
    result, protected, grouped = [], {}, set()
    for row in cache:
        if not private_record(row) or row["ID"] in grouped:
            continue
        description = row.get("Description") or ""
        match = CACHE_MARKER.search(description)
        runtime = description.startswith(("[stage-1 4/7] COPY --from=builder --chown=caratcraft:",
                                          "[stage-1 4/8] COPY --from=builder --chown=caratcraft:"))
        if not runtime and not match and not legacy_java(row, by_id):
            continue
        java = not match or bool(match[1])
        group = runtime_group(row, by_id, children) if runtime else cache_group(row, children, java)
        if not group:
            protect(protected, "linked", max(0, row.get("Size") or 0))
            grouped.add(row["ID"])
            continue
        ids = [entry["ID"] for entry in reversed(group)]
        grouped.update(ids)
        size = sum(max(0, entry.get("Size") or 0) for entry in group)
        dates = [cache_last_used(entry) for entry in group]
        used = max(dates) if all(dates) else None
        if not used or used > now or not size:
            reason = "invalidTime" if size else "noReclaimableBytes"
            for entry in group:
                protect(protected, reason, max(0, entry.get("Size") or 0))
            continue
        source = "后端打包" if runtime else "后端编译" if java else "管理端编译"
        evidence = ("项目运行用户、双服务程序和后续打包步骤均匹配" if runtime else
                    "项目专用构建标记" if match else "旧版后端编译命令、Maven 配置及四个业务模块输入均匹配")
        result.append({"kind": "cache", "id": row["ID"], "cacheIds": ids, "bytes": size,
                       "lastUsed": used.isoformat(),
                       "label": f"{source} · {used.date()}",
                       "protection": evidence,
                       "impact": f"仅回收本次构建的 {len(ids)} 条私有缓存，下次可能需要重新编译。"})
    for row in cache:
        if row.get("ID") in grouped:
            continue
        description = row.get("Description") or ""
        if row.get("Shared") is not False or row.get("InUse") is not False:
            reason = "sharedOrInUse"
        elif row.get("Type") == "exec.cachemount":
            reason = "dependencyMount"
        elif row.get("Type") == "source.local" or re.search(r"\bCOPY\b", description):
            reason = "untaggedInput"
        else:
            reason = "unknown"
        protect(protected, reason, max(0, row.get("Size") or 0))
    return result, protected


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
        return execute_candidates([by_key[key] for key in selected])


def execute_candidates(rows):
    """仅供持有维护锁并已核对保护范围的内部操作使用, 保留逐项执行复核."""
    results = []
    before = shutil.disk_usage(upgrades.STATE).free
    for row in rows:
        released = None
        try:
            if row["kind"] == "archive":
                folder = upgrades.job_path(str(uuid.UUID(row["id"]))).parent
                archive = folder / "package" / "images.tar"
                if not file_size(archive):
                    results.append({"label": row["label"], "state": "SKIPPED", "reason": "镜像归档已不存在"})
                    continue
                allocated = archive.stat()
                released = allocated.st_blocks * 512 if allocated.st_nlink == 1 else 0
                archive.unlink()
            elif row["kind"] == "image":
                image = docker_api.request("/images/" + row["id"] + "/json")
                labels = image.get("Config", {}).get("Labels") or {}
                if "build" in row:
                    tags = image_tags(image)
                    build = local_build(labels, tags) or archived_build(row["id"], labels, tags)
                    unchanged = not image.get("RepoDigests") and build == row["build"]
                elif "release" in row:
                    unchanged = matches_historic_image(image, row["release"], labels)
                else:
                    unchanged = image_tags(image) == [row["tag"]] and not image.get("RepoDigests")
                if image["Id"] != row["id"] or not unchanged:
                    raise ValueError("镜像标签或发行归属已变化")
                docker_api.run(["docker", "image", "rm", "--no-prune", row["id"]], timeout=20)
            elif row["kind"] == "worker":
                docker_api.run(["docker", "container", "rm", row["id"]], timeout=20)
            elif row["kind"] == "cache":
                # 从叶节点开始, 只提交签名清单中的精确 ID, 禁止全局清理或自动扩大范围.
                released = 0
                for identifier in row["cacheIds"]:
                    amount = docker_api.prune_build_cache(identifier)
                    if amount is None:
                        results.append({"label": row["label"], "state": "SKIPPED",
                                        "releasedBytes": released, "reason": "依赖或使用状态已变化，后续步骤已停止"})
                        break
                    released += amount
                if amount is None:
                    continue
            results.append({"label": row["label"], "state": "SUCCEEDED", "success": True, "releasedBytes": released})
        except (OSError, RuntimeError, ValueError):
            results.append({"label": row["label"], "state": "FAILED", "success": False,
                            "releasedBytes": released if row["kind"] == "cache" else None,
                            "reason": "部分步骤已回收，请重新盘点" if row["kind"] == "cache" and released
                            else "未能确认释放，请重新盘点"})
    counts = {state: sum(row["state"] == state for row in results) for state in ("SUCCEEDED", "SKIPPED", "FAILED")}
    return {"items": results, "counts": counts,
            "reportedBytes": sum(row.get("releasedBytes") or 0 for row in results),
            "diskChangeBytes": shutil.disk_usage(upgrades.STATE).free - before}
