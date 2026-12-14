"""在隔离目录验证历史资源清理, 不连接 Docker 或运行数据库."""

from datetime import datetime, timedelta, timezone
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
import uuid
from urllib.parse import parse_qs, urlsplit

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "deploy/maintenance"))
import resources
import upgrades


class ResourceCleanupTests(unittest.TestCase):
    """验证预览、执行及受保护升级产物的保留条件."""

    def test_old_build_needs_all_image_labels_and_no_references(self):
        """不设固定等待期, 仍保护回退、其他部署、未知标签及异常时间."""
        labels = {"com.docker.compose.project": resources.docker_api.PROJECT,
                  "com.docker.compose.service": "nginx",
                  resources.SOURCE_LABEL: "f" * 64, "org.opencontainers.image.revision": "a" * 40}
        base = {"Id": "sha256:" + "a" * 64, "Labels": labels, "Created": 1,
                "Containers": 0, "Size": 1024, "SharedSize": 512}
        choices, _ = resources.image_actions([base], set(), {}, True)
        self.assertEqual(choices[0]["bytes"], 512)
        now = int(resources.time.time())
        self.assertTrue(resources.image_actions([{**base, "Created": now}], set(), {}, True)[0])
        for changes in ({"Containers": 1}, {"RepoTags": ["not-this-project:old"]},
                        {"RepoDigests": ["repo@other"]}, {"Created": now + 600},
                        {"Labels": dict(labels, **{"com.docker.compose.project": "other"})},
                        {"Labels": {resources.SOURCE_LABEL: "f" * 64}}):
            self.assertFalse(resources.image_actions([{**base, **changes}], set(), {}, True)[0])
        self.assertFalse(resources.image_actions([base], {base["Id"]}, {}, True)[0])
        self.assertFalse(resources.image_actions([base], set(), {}, False)[0])

    def test_legacy_image_requires_verified_copy_history(self):
        """旧构建的通用标签不构成归属证明, 每一步都必须匹配."""
        labels = {resources.SOURCE_LABEL: "workspace", resources.VERSION_LABEL: "0.1.4",
                  "org.opencontainers.image.revision": "archive"}
        row = {"Id": "sha256:" + "b" * 64, "Labels": labels, "Created": 1, "Containers": 0}
        history = [{"CreatedBy": command} for command in (
            "COPY release.json /usr/share/nginx/html/release.json # buildkit", "EXPOSE [80/tcp]",
            "COPY legal/ /usr/share/nginx/html/legal/ # buildkit",
            "COPY apps/miniapp/static/images/ /usr/share/nginx/html/static/images/ # buildkit",
            "COPY /workspace/dist/ /usr/share/nginx/html/ # buildkit",
            "COPY deploy/nginx/default.conf /etc/nginx/conf.d/default.conf # buildkit",
            "LABEL org.opencontainers.image.revision=archive io.caratcraft.source-digest=workspace")]
        with patch.object(resources.docker_api, "request", return_value=history) as read:
            self.assertFalse(resources.image_actions([row], {row["Id"]}, {}, True)[0])
            self.assertFalse(resources.image_actions([row], set(), {}, False)[0])
            read.assert_not_called()
            self.assertEqual(resources.image_actions([row], set(), {}, True)[0][0]["build"]["service"], "nginx")
            history[3]["CreatedBy"] = "COPY other"
            self.assertFalse(resources.image_actions([row], set(), {}, True)[0])

    def test_runtime_cache_must_be_private_linear_and_project_owned(self):
        """仅允许完整双服务链, 共享父层不得被选中, 任一陌生分支或使用中步骤都阻断."""
        for total in (7, 8):
            steps = [next(iter(resources.RUNTIME_USERS))] + [
                f"[stage-1 {index}/{total}] {command}"
                for index, command in enumerate(resources.RUNTIME_COPIES[:total - 3], start=4)]
            records = [{"ID": f"layer{index:010d}", "Type": "regular", "Description": command,
                        "Parents": [f"layer{index - 1:010d}"] if index else [], "Shared": index == 0,
                        "InUse": False, "Size": 10, "CreatedAt": datetime.now(timezone.utc).isoformat()}
                       for index, command in enumerate(steps)]
            actions, _ = resources.cache_actions(records)
            self.assertEqual(actions[0]["cacheIds"], [item["ID"] for item in records[:0:-1]])
            for index, replacement in [(0, {"Description": "other"}), (2, {"Shared": True}),
                                       (3, {"InUse": True}), (4, {"Description": "other"})]:
                with patch.dict(records[index], replacement):
                    self.assertFalse(resources.cache_actions(records)[0])
            self.assertFalse(resources.cache_actions(records + [{**records[2], "ID": "unexpected0001"}])[0])

    def test_java_build_group_proves_inputs_and_protects_dependencies(self):
        """旧编译记录核对父步骤及所有子步骤, 签名只覆盖逆序列出的精确缓存组."""
        old = (datetime.now(timezone.utc) - timedelta(days=12)).isoformat()
        steps = [*reversed(resources.JAVA_INPUTS),
                 "mount / from exec /bin/sh -c mvn -o -B -s /workspace/maven-settings.xml "
                 "-Pdev -pl platform-admin,platform-api -am package -Dmaven.test.skip=true",
                 *resources.JAVA_OUTPUTS]
        records = []
        for index, step in enumerate(steps):
            records.append({"ID": f"cache{index:010d}", "Type": "regular", "Description": step,
                            " Parents": [records[-1]["ID"]] if index else [],
                            "CreatedAt": old, "Shared": False, "InUse": False, "Size": 10})
        actions, protected = resources.cache_actions(records)
        self.assertEqual(actions[0]["cacheIds"], [r["ID"] for r in records[-3:][::-1]])
        self.assertEqual(actions[0]["bytes"], 30)
        self.assertEqual(protected["untaggedInput"]["count"], 5)
        with patch.dict(records[6], {"LastUsedAt": datetime.now(timezone.utc).isoformat()}):
            self.assertEqual(resources.cache_actions(records)[0][0]["cacheIds"], actions[0]["cacheIds"])
        for index, change in [(0, {"Description": "COPY other /workspace"}), (6, {"InUse": True}),
                              (7, {"Shared": True}), (6, {"LastUsedAt": "invalid"}),
                              (6, {"LastUsedAt": (datetime.now(timezone.utc) + timedelta(days=1)).isoformat()}),
                              (7, {"Description": "other"}), (5, {"Type": "exec.cachemount"})]:
            with patch.dict(records[index], change):
                self.assertFalse(resources.cache_actions(records)[0])
        self.assertFalse(resources.cache_actions(records[5:])[0])
        self.assertFalse(resources.cache_actions(records + [{**records[-1], "ID": "othercache001"}])[0])

    def test_private_cache_uses_exact_id_without_retention_period(self):
        """只检查发给模拟引擎的过滤条件, 不连接 Docker."""
        identifier = "cache00000001"
        with patch.object(resources.docker_api, "DockerConnection") as factory:
            connection = factory.return_value
            response = connection.getresponse.return_value
            response.status = 200
            response.read.return_value = b'{"CachesDeleted":["cache00000001"],"SpaceReclaimed":42}'
            self.assertEqual(resources.docker_api.prune_build_cache(identifier), 42)
            method, url = connection.request.call_args.args
            self.assertEqual(method, "POST")
            filters = json.loads(parse_qs(urlsplit(url).query)["filters"][0])
            self.assertEqual(filters, {"id": {"^cache00000001$": True}, "private": {}, "type": {"regular": True}})
            with self.assertRaises(ValueError):
                resources.docker_api.prune_build_cache(".*")
            connection.request.assert_called_once()

    def test_cache_cleanup_only_uses_confirmed_steps(self):
        """模拟引擎拒绝子步骤后禁止继续, 复查签名变化时不触发任何操作."""
        item = {"kind": "cache", "id": "cache00000001", "label": "后端",
                "cacheIds": ["cache00000002", "cache00000001"]}
        secret = b"test"
        with (patch.object(upgrades, "task_lock"), patch.object(upgrades, "assert_idle"),
              patch.object(resources, "snapshot", return_value={"candidates": [item]}),
              patch.object(resources.shutil, "disk_usage"), patch.object(resources.docker_api, "prune_build_cache") as prune):
            preview = resources.preview(secret)
            form = {"plan": preview["plan"], "expires": preview["expires"], "selected": ["cache:" + item["id"]]}
            prune.return_value = None
            self.assertEqual(resources.cleanup(form, secret)["counts"]["SKIPPED"], 1)
            prune.assert_called_once_with("cache00000002")
            prune.reset_mock()
            prune.side_effect = [12, 42]
            self.assertEqual(resources.cleanup(form, secret)["reportedBytes"], 54)
            self.assertEqual([call.args[0] for call in prune.call_args_list], item["cacheIds"])
            item["cacheIds"].reverse()
            with self.assertRaises(ValueError):
                resources.cleanup(form, secret)
            self.assertEqual(prune.call_count, 2)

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
