"""只使用隔离文件与模拟 Docker 核对平台升级自动清理."""

from datetime import datetime, timedelta, timezone
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
import uuid

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "deploy/maintenance"))
import retention
import resources
import upgrades


class RetentionTest(unittest.TestCase):
    """模拟连续五次成功升级, 只在当前临时维护目录中写入."""

    def setUp(self):
        """生成与真实任务相同的镜像引用、备份及校验登记."""
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.state = Path(temporary.name)
        self.enterContext(patch.multiple(upgrades, STATE=self.state, CONTROL=self.state / "control"))
        self.jobs = []
        self.images = []
        original = {"mode": "SOURCE", "deployment": self.deployment(0)}
        for index in range(1, 6):
            identifier = str(uuid.uuid4())
            deployment = self.deployment(index)
            version = "1.0." + str(index)
            updated = (datetime.now(timezone.utc) - timedelta(days=5 * (5 - index))).isoformat()
            job = {"id": identifier, "status": "SUCCEEDED", "updatedAt": updated, "version": version,
                   "manifest": {"deployment": deployment}, "original": original, "backupComplete": True}
            folder = upgrades.job_path(identifier).parent
            (folder / "package").mkdir(parents=True)
            (folder / "package/images.tar").write_bytes(b"archive")
            directory = folder / "backup"
            directory.mkdir()
            for name in retention.FILES[:2]:
                (directory / name).write_bytes(b"fixture")
            upgrades.atomic(directory / "checksums.json",
                            {name: resources.packages.digest(directory / name) for name in retention.FILES[:2]})
            upgrades.atomic(upgrades.job_path(identifier), job)
            self.jobs.append(job)
            original = {"mode": "OFFLINE", "jobId": identifier, "status": "READY",
                        "deployment": deployment, "version": version}
            for item in deployment.values():
                labels = {resources.VERSION_LABEL: version, resources.SOURCE_LABEL: item["sourceDigest"]}
                self.images.append({"Id": item["id"], "Labels": labels, "Config": {"Labels": labels},
                                    "Containers": 0, "Size": 100, "SharedSize": 10})
        self.installed = original
        upgrades.atomic(self.state / "installed.json", original)
        self.enterContext(patch.object(upgrades, "running_images", return_value=original["deployment"]))
        self.health = {"Image": original["deployment"]["backend"]["id"], "State": {"Health": {"Status": "healthy"}}}
        self.enterContext(patch.object(resources.docker_api, "inspect", return_value=self.health))
        self.enterContext(patch.object(resources.docker_api, "request", side_effect=self.engine))
        self.remove = self.enterContext(patch.object(resources.docker_api, "run"))

    @staticmethod
    def deployment(index):
        """生成独立且可识别的三个组件编号."""
        return {name: {"id": "sha256:" + f"{index * 3 + number:064x}", "sourceDigest": "e" * 64}
                for number, name in enumerate(("backend", "admin-ui", "maintenance"))}

    def engine(self, path):
        """记录第二次升级的一个容器引用, 拒绝任何未声明的请求."""
        if path == "/system/df":
            return {"Images": self.images, "BuildCache": [{"ID": "shared"}]}
        if path == "/containers/json?all=true":
            return [{"ImageID": self.images[3]["Id"], "State": "exited"}]
        return next(row for row in self.images if path == "/images/" + row["Id"] + "/json")

    def test_retention_and_repeat(self):
        """当前和上一版受保护, 三份可验证备份留存, 重复触发不执行二次删除."""
        self.images[1]["RepoTags"] = ["another-project:local"]
        self.images[2]["RepoDigests"] = ["another-project@sha256:ref"]
        retention.run_due()
        self.assertEqual([call.args[0] for call in self.remove.call_args_list],
                         [["docker", "image", "rm", "--no-prune", self.images[i]["Id"]] for i in (0, 4, 5, 6, 7, 8)])
        for index, job in enumerate(self.jobs):
            folder = upgrades.job_path(job["id"]).parent
            self.assertEqual((folder / "package/images.tar").exists(), index >= 3)
            self.assertEqual((folder / "backup/database.sql").exists(), index >= 2)
            self.assertTrue((folder / "job.json").exists())
        retention.run_due()
        self.assertEqual(self.remove.call_count, 6)

    def test_recent(self):
        """密集升级时保留三天内的归档、镜像和备份."""
        for job in self.jobs:
            job["updatedAt"] = upgrades.timestamp()
            upgrades.atomic(upgrades.job_path(job["id"]), job)
        retention.run_due()
        self.remove.assert_not_called()
        for job in self.jobs:
            folder = upgrades.job_path(job["id"]).parent
            self.assertTrue((folder / "package/images.tar").exists())
            self.assertTrue((folder / "backup/database.sql").exists())

    def test_corrupt_or_unhealthy(self):
        """最新备份损坏或服务异常均保留现场."""
        for status in ("unhealthy", "healthy"):
            self.health["State"]["Health"]["Status"] = status
            (upgrades.job_path(self.jobs[-1]["id"]).parent / "backup/uploads.tar").write_bytes(b"damaged")
            with self.assertRaises(ValueError):
                retention.run_due()
            self.remove.assert_not_called()
        self.assertTrue((upgrades.job_path(self.jobs[0]["id"]).parent / "package/images.tar").exists())

    def test_recovery_and_lock(self):
        """维护锁、待恢复标记和失败恢复任务保留各自材料."""
        with upgrades.task_lock(), self.assertRaises(ValueError):
            retention.run_due()
        upgrades.CONTROL.mkdir()
        marker = upgrades.CONTROL / "maintenance"
        marker.write_text(self.jobs[0]["id"])
        with self.assertRaises(ValueError):
            retention.run_due()
        self.remove.assert_not_called()
        marker.unlink()
        first = self.jobs[0]
        first["status"] = "FAILED_RECOVERED"
        upgrades.atomic(upgrades.job_path(first["id"]), first)
        retention.run_due()
        folder = upgrades.job_path(first["id"]).parent
        self.assertTrue((folder / "backup/database.sql").exists())
        self.assertTrue((folder / "package/images.tar").exists())

    def test_shortage(self):
        """空间提示只预估可清理的镜像包, 不触发清理."""
        self.assertIn("还差 2 MiB", upgrades.space_message(1048577, 0))
        self.remove.assert_not_called()
