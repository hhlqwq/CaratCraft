"""在隔离目录验证历史资源清理, 不连接 Docker 或运行数据库."""

from datetime import datetime, timedelta, timezone
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
import uuid

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "deploy/maintenance"))
import resources
import upgrades


class ResourceCleanupTests(unittest.TestCase):
    """验证预览、执行及受保护升级产物的保留条件."""

    def test_plan_keeps_backups_and_requires_current_candidates(self):
        """旧镜像归档可以清理, 最新两次的回滚材料和全部备份保持原样."""
        docker_state = {"Images": [], "BuildCache": [], "LayersSize": 0}
        with tempfile.TemporaryDirectory() as temp:
            state = Path(temp)
            with (patch.object(upgrades, "STATE", state),
                  patch.object(upgrades, "CONTROL", state / "control"),
                  patch.object(resources.docker_api, "request",
                               side_effect=lambda path: docker_state if path == "/system/df" else []),
                  patch.object(resources.docker_api, "run") as run):
                jobs = []
                for age in (30, 20, 15):
                    identifier = str(uuid.uuid4())
                    jobs.append(identifier)
                    path = upgrades.job_path(identifier)
                    (path.parent / "backup").mkdir(parents=True)
                    (path.parent / "package").mkdir()
                    (path.parent / "backup" / "database.sql").write_text("隔离备份")
                    (path.parent / "package" / "images.tar").write_bytes(b"old mirror")
                    path.write_text(json.dumps({
                        "id": identifier, "version": "0.1.8", "status": "SUCCEEDED",
                        "backupComplete": True,
                        "updatedAt": (datetime.now(timezone.utc) - timedelta(days=age)).isoformat(),
                    }))
                with patch.object(resources.docker_api, "request", side_effect=AssertionError("不应访问 Docker")):
                    inventory = resources.backup_inventory()
                    self.assertEqual([row["id"] for row in inventory["history"]], jobs[::-1])
                    self.assertTrue(all(not row["backupComplete"] for row in inventory["history"]))
                secret = b"isolated-preview-secret"
                preview = resources.preview(secret)
                self.assertEqual([job["id"] for job in preview["candidates"]], jobs[:1])
                form = {key: preview[key] for key in ("expires", "plan")}
                with self.assertRaisesRegex(ValueError, "选择不在"):
                    resources.cleanup({**form, "selected": ["archive:" + jobs[1]]}, secret)
                form["selected"] = ["archive:" + jobs[0]]
                self.assertTrue(resources.cleanup(form, secret)["items"][0]["success"])
                with self.assertRaisesRegex(ValueError, "重新预览"):
                    resources.cleanup(form, secret)
                for index, identifier in enumerate(jobs):
                    folder = upgrades.job_path(identifier).parent
                    self.assertTrue((folder / "backup" / "database.sql").is_file())
                    self.assertEqual((folder / "package" / "images.tar").is_file(), index > 0)
                run.assert_not_called()


if __name__ == "__main__":
    unittest.main()
