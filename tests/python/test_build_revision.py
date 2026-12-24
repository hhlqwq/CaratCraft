"""离线比较两平台真实摘要实现, 不连接Docker或读取私人配置."""

import hashlib
from datetime import datetime
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]


class BuildRevisionTest(unittest.TestCase):
    """以真实源码和独立计算验证两个入口执行同一摘要契约."""

    def test_platform_revisions_match_and_follow_build_inputs(self):
        """两平台使用同一清单, 只有该镜像的输入变更时更新摘要."""
        powershell = shutil.which("pwsh") or shutil.which("powershell")
        bash = os.environ.get("CARATCRAFT_BASH")
        if not powershell or not bash:
            self.skipTest("Requires PowerShell and CARATCRAFT_BASH")
        inputs = (ROOT / "deploy/build-inputs.txt").read_text("utf-8")
        self.assertIn("deploy/build-inputs.txt text eol=lf", (ROOT / ".gitattributes").read_text("utf-8"))
        scopes = {"backend": [], "admin-ui": [], "maintenance": []}
        parent = Path(os.environ.get("CARATCRAFT_TEST_TEMP", "D:/tmp/hailongcodex")) / datetime.now().strftime("%Y-%m-%d")
        parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix="image-inputs-", dir=parent) as directory:
            fixture = Path(directory)
            for line in inputs.splitlines():
                scope, relative = line.split(" ", 1)
                if (ROOT / relative).is_dir():
                    relative += "/fixture.txt"
                path = fixture / relative
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(b"public input")
                scopes[scope].append(relative)
            (fixture / "deploy/build-inputs.txt").write_text(inputs, encoding="utf-8", newline="\n")

            def revisions():
                """对照独立摘要算法及两端真实脚本."""
                expected = []
                for names in scopes.values():
                    manifest = "".join(f"{name}:{hashlib.sha256((fixture / name).read_bytes()).hexdigest().upper()}\n"
                                       for name in sorted(names))
                    expected.append(hashlib.sha256(manifest.encode()).hexdigest())
                env = dict(os.environ, CARATCRAFT_REVISION_FIXTURE=str(fixture),
                           CARATCRAFT_REVISION_SOURCE=str(ROOT / "deploy/tools/dev.ps1"))
                ps = r"""
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
$ProjectRoot = $env:CARATCRAFT_REVISION_FIXTURE
$WorkspaceRoot = $ProjectRoot
$EnvExample = Join-Path $ProjectRoot 'deploy/.env.example'
$Tokens = $null; $Errors = $null
$Ast = [Management.Automation.Language.Parser]::ParseFile($env:CARATCRAFT_REVISION_SOURCE, [ref]$Tokens, [ref]$Errors)
foreach ($Definition in $Ast.FindAll({ param($Node) $Node -is [Management.Automation.Language.FunctionDefinitionAst] }, $false)) {
    . ([scriptblock]::Create($Definition.Extent.Text))
}
if ($Errors.Count) { throw ($Errors -join "`n") }
function Invoke-EnvironmentTool {
    param([string]$Command)
    if ($Command -eq 'installed-deployment') {
        foreach ($Index in 1..3) { "sha256:$(([string]$Index) * 64) $(('f') * 64)" }
    } elseif ($Command -eq 'release-version') {
        return '0.1.2'
    }
}
$Pointer = Join-Path $ProjectRoot 'deploy/private/installed.json'
$null = New-Item -ItemType Directory -Path (Split-Path -Parent $Pointer) -Force
$null = New-Item -ItemType File -Path $Pointer
try {
    Set-StartRevisions
    $Targets = @(Get-LocalImages)
    if (!$script:OfflineInstall -or $env:BUILD_RELEASE_VERSION -or
        $Targets[2].Name -cne ('sha256:' + ('1' * 64)) -or
        $Targets[3].Name -cne ('sha256:' + ('2' * 64)) -or
        $Targets[4].Name -cne ('sha256:' + ('3' * 64)) -or
        $Targets[2].Digest -cne ('f' * 64)) {
        throw 'Start未使用离线安装镜像'
    }
    Set-BuildRevisions
    $Targets = @(Get-LocalImages)
    if ($script:OfflineInstall -or $env:BUILD_RELEASE_VERSION -cne '0.1.2' -or
        $Targets[2].Name -cne 'carat-craft-backend:local' -or
        $Targets[3].Name -cne 'carat-craft-admin-ui:local' -or
        $Targets[4].Name -cne 'carat-craft-maintenance:local') {
        throw 'Build或Release未使用源码镜像'
    }
} finally {
    Remove-Item -LiteralPath $Pointer
}
Write-Output "RESULT=$env:BACKEND_BUILD_REVISION,$env:ADMIN_UI_BUILD_REVISION,$env:MAINTENANCE_BUILD_REVISION"
"""
                result = subprocess.run([powershell, "-NoProfile", "-Command", ps], env=env, check=True,
                                        capture_output=True, text=True, encoding="utf-8")
                self.assertEqual(expected, result.stdout.splitlines()[-1].removeprefix("RESULT=").split(","))
                shell = r"""
ROOT_DIR="$PWD"; eval "$(sed '/^ROOT_DIR=/d; /^if \[\[ \$# -gt 0/,$d' deploy/tools/dev.sh)"
ROOT_DIR="$(cd "$1" && pwd)"
ENV_EXAMPLE="$ROOT_DIR/deploy/.env.example"
run_environment_tool() { if [[ "$1" == release-version ]]; then echo 0.1.0; fi; }
set_build_revisions
printf '%s\n' "$BACKEND_BUILD_REVISION" "$ADMIN_UI_BUILD_REVISION" "$MAINTENANCE_BUILD_REVISION"
"""
                result = subprocess.run([bash, "-c", shell, "fixture", fixture.as_posix()], check=True,
                                        cwd=ROOT, capture_output=True, text=True, encoding="utf-8")
                self.assertEqual(expected, result.stdout.splitlines())
                return expected

            before = revisions()
            for relative in ("README.md", "AGENTS.md", "deploy/.env", ".git/config",
                             "apps/miniapp/pages/demo.js", "apps/miniapp/pages/demo.wxml", "apps/miniapp/pages/demo.wxss",
                             "apps/miniapp/project.config.json", "apps/admin-ui/.env.local",
                             "backend/platform-admin/src/main/application-local.yml", "backend/platform-admin/src/test/ignored.java", "apps/admin-ui/README.md"):
                local = fixture / relative
                local.parent.mkdir(parents=True, exist_ok=True)
                local.write_bytes(b"excluded change")
            self.assertEqual(before, revisions())
            (fixture / "apps/admin-ui/src/fixture.txt").write_bytes(b"Vue change")
            vue = revisions()
            self.assertEqual(before[0], vue[0])
            self.assertNotEqual(before[1], vue[1])
            (fixture / "backend/platform-admin/src/main/fixture.txt").write_bytes(b"Java change")
            java = revisions()
            self.assertEqual(vue[1], java[1])
            self.assertNotEqual(vue[0], java[0])
            (fixture / "apps/miniapp/static/images/fixture.txt").write_bytes(b"shared image change")
            shared = revisions()
            self.assertEqual(java[0], shared[0])
            self.assertNotEqual(java[1], shared[1])

    def test_bash_no_build_checks_images_and_stops_on_failure(self):
        """显式禁止构建时只检查镜像, 镜像失配不再启动服务."""
        bash = os.environ.get("CARATCRAFT_BASH")
        if not bash:
            self.skipTest("需要CARATCRAFT_BASH")
        prefix = r'''ROOT_DIR="$PWD"; eval "$(sed '/^ROOT_DIR=/d; /^if \[\[ \$# -gt 0/,$d' deploy/tools/dev.sh)"; '''
        functions = r'''compose() { printf '%s\n' "$*"; }
assert_local_images() { return 0; }
run_environment_tool() { return 0; }
assert_data_volumes() { return 0; }
NO_BUILD=true
BACKEND_BUILD_REVISION=java
ADMIN_UI_BUILD_REVISION=vue
docker() {
    case "$1 $2 ${!#}" in
        'image inspect carat-craft-backend:local'|'image inspect carat-craft-admin-ui:local') echo 'image-id' ;;
        'container inspect platform-nginx') echo 'image-id vue healthy' ;;
        'container inspect platform-admin'|'container inspect platform-api') echo 'image-id java healthy' ;;
        'exec platform-nginx '*)
            [[ "${!#}" == *'http://127.0.0.1/platform-framework-api/'* &&
                "${!#}" != *'/app/'* && "${!#}" != *'/internal/'* ]] ;;
        *) return 1 ;;
    esac
}
assert_database_ready() { return 0; }
apply_automatic_migrations() { echo migration; }
show_access_info() { echo ready; }
# 隔离状态标记创建, 不写入真实工作区.
mkdir() { return 0; }
start_local_environment
'''
        result = subprocess.run([bash, "-c", prefix + functions], cwd=ROOT,
                                capture_output=True, text=True, encoding="utf-8", check=True)
        self.assertEqual(result.stdout.strip().splitlines(), [
            "up --detach --no-recreate --no-build --pull never --wait --wait-timeout 300 mysql redis",
            "up --detach --no-deps --no-build --pull never --wait --wait-timeout 120 maintenance",
            "exec -T maintenance python /app/server.py guard",
            "exec -T maintenance python /app/server.py repair-permissions",
            "migration",
            "up --detach --no-deps --no-build --pull never --wait --wait-timeout 300 platform-admin platform-api nginx",
            "platform-admin：镜像一致，健康",
            "platform-api：镜像一致，健康",
            "platform-nginx：镜像一致，健康",
            "代理验证通过：管理台、后台与 API 根路径。",
            "exec -T maintenance python /app/server.py record-install",
            "ready"])
        functions += r'''assert_local_images() { return 1; }
show_startup_diagnostics() { echo failed; }
start_local_environment
'''
        result = subprocess.run([bash, "-c", prefix + functions], cwd=ROOT,
                                capture_output=True, text=True, encoding="utf-8")
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(result.stdout.strip().splitlines()[-1], "ready")
        self.assertNotIn("failed", result.stdout)

    def test_bash_build_release_and_start_select_separate_images(self):
        """使用标准入口和Docker替身, 验证离线安装时的镜像选择与增量构建."""
        bash = os.environ.get("CARATCRAFT_BASH")
        node = shutil.which("node")
        if not bash or not node:
            self.skipTest("需要CARATCRAFT_BASH和Node.js运行隔离夹具")
        parent = Path(os.environ.get("CARATCRAFT_TEST_TEMP", "D:/tmp/hailongcodex")) / datetime.now().strftime("%Y-%m-%d")
        parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix="image-selection-", dir=parent) as directory:
            fixture = Path(directory)
            for relative in ("release.json", "tools/maintenance/dev-env.cjs", "deploy/tools/dev.sh",
                             "deploy/tools/migrations.sh",
                             "deploy/tools/启动系统（Mac）.command", "deploy/tools/制作发行包（Mac）.command"):
                target = fixture / relative
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(ROOT / relative, target)
            version = json.loads((fixture / "release.json").read_text("utf-8"))["version"]
            installed = {
                "mode": "OFFLINE",
                "version": "0.1.1",
                "deployment": {
                    scope: {"id": "sha256:" + str(index) * 64, "sourceDigest": chr(96 + index) * 64}
                    for index, scope in enumerate(("backend", "admin-ui", "maintenance"), 1)
                },
            }
            installed_path = fixture / "deploy/private/installed.json"
            installed_path.parent.mkdir()
            installed_path.write_text(json.dumps(installed), encoding="utf-8")
            (fixture / "deploy/.env").touch()
            (fixture / "deploy/.env.example").touch()
            (fixture / ".private").mkdir()
            (fixture / ".private/release-signing.pem").touch()
            (fixture / "metadata").mkdir()
            for item in installed["deployment"].values():
                (fixture / "metadata" / item["id"].replace(":", "-")).write_text(
                    f"{item['sourceDigest']} {installed['version']}\n", encoding="utf-8")
            (fixture / "vue.txt").write_text("初始输入", encoding="utf-8")
            (fixture / "deploy/build-inputs.txt").write_text(
                "backend release.json\nadmin-ui release.json\nadmin-ui vue.txt\nmaintenance release.json\n",
                encoding="utf-8", newline="\n")

            # 替换宿主机操作边界, 保留真实入口分发、镜像选择、摘要和版本检查.
            stubs = r"""
assert_docker_ready() { :; }
acquire_local_operation() { :; }
finish_local_operation() { :; }
assert_host_disk() { :; }
prepare_local_start() { :; }
assert_startup_configuration() { :; }

compose() {
    [[ "$1" == build ]] || return 1
    local service image digest
    while read -r service image digest; do
        [[ "$service" == "$2" ]] || continue
        printf '%s %s\n' "$digest" "$BUILD_RELEASE_VERSION" > "$ROOT_DIR/metadata/${image//:/-}"
        echo "build $service $image" >> "$ROOT_DIR/trace"
        return
    done < <(local_images)
    return 1
}

docker() {
    local image="${!#}"
    if [[ "$1 $2" == 'image inspect' ]]; then
        if [[ "$image" == */node:24-alpine ]]; then
            [[ -f "$ROOT_DIR/metadata/node" ]]
            return $?
        fi
        [[ "$image" != m.daocloud.io/* ]] || return 0
        if [[ "$3" == --format && "$4" != *org.opencontainers.image.version* ]]; then
            cut -d ' ' -f 1 "$ROOT_DIR/metadata/${image//:/-}"
        else
            cat "$ROOT_DIR/metadata/${image//:/-}"
        fi
    elif [[ "$1" == pull && "$image" == */node:24-alpine ]]; then
        touch "$ROOT_DIR/metadata/node"
        echo 'Downloaded helper image'
    elif [[ "$1" == run && "$*" == *'node tools/maintenance/dev-env.cjs '* ]]; then
        echo "${!#}" >> "$ROOT_DIR/trace"
        "$FIXTURE_NODE" "$ROOT_DIR/tools/maintenance/dev-env.cjs" "${!#}"
    elif [[ "$1" == run && "$*" == *'carat-craft-maintenance:local python /source/tools/delivery/package-release.py'* ]]; then
        assert_local_images || return 1
        echo "package $BUILD_RELEASE_VERSION" >> "$ROOT_DIR/trace"
    else
        return 1
    fi
}

start_local_environment() {
    build_local_environment || return 1
    assert_local_images || return 1
    local_images >> "$ROOT_DIR/trace"
}
"""
            script = fixture / "deploy/tools/dev.sh"
            text = script.read_text("utf-8")
            marker = 'if [[ $# -gt 0 && "$1" != --* ]]; then'
            self.assertIn(marker, text)
            script.write_text(text.replace(marker, stubs + "\n" + marker, 1), encoding="utf-8", newline="\n")

            def run(entry, expected_status=0):
                """运行隔离标准入口, 返回选择和构建轨迹."""
                trace = fixture / "trace"
                trace.write_text("", encoding="utf-8")
                env = dict(os.environ, FIXTURE_NODE=node, GIT_OPTIONAL_LOCKS="0",
                           CARATCRAFT_BACKEND_IMAGE=installed["deployment"]["backend"]["id"])
                command = [bash, "deploy/tools/dev.sh", "build"] if entry == "build" else [
                    bash, f"deploy/tools/{entry}（Mac）.command"]
                result = subprocess.run(command, stdin=subprocess.DEVNULL, cwd=fixture, text=True,
                                        encoding="utf-8", capture_output=True, timeout=20,
                                        env=env)
                self.assertEqual(result.returncode, expected_status, result.stdout + result.stderr)
                return trace.read_text("utf-8").splitlines(), result.stderr

            build, _ = run("build")
            self.assertEqual(build, ["release-version", "build platform-admin carat-craft-backend:local",
                                     "build nginx carat-craft-admin-ui:local",
                                     "build maintenance carat-craft-maintenance:local"])
            release, _ = run("制作发行包")
            self.assertEqual(release, ["release-version", f"package {version}"])
            (fixture / "vue.txt").write_text("未提交的Vue修改", encoding="utf-8")
            release, _ = run("制作发行包")
            self.assertEqual(release, ["release-version", "build nginx carat-craft-admin-ui:local",
                                       f"package {version}"])

            metadata = fixture / "metadata/carat-craft-backend-local"
            digest = metadata.read_text("utf-8").split()[0]
            metadata.write_text(f"{digest} 0.1.1\n", encoding="utf-8")
            build, _ = run("build")
            self.assertEqual(build, ["release-version", "build platform-admin carat-craft-backend:local"])
            start, _ = run("启动系统")
            self.assertEqual(start[0], "installed-deployment")
            self.assertEqual(len(start), 6)
            for service, item in zip(("platform-admin", "nginx", "maintenance"), installed["deployment"].values()):
                self.assertIn(f"{service} {item['id']} {item['sourceDigest']}", start)
            self.assertEqual(json.loads(installed_path.read_text("utf-8")), installed)
            self.assertEqual(list((fixture / "releases").iterdir()), [])

            first_image = next(iter(installed["deployment"].values()))["id"]
            (fixture / "metadata" / first_image.replace(":", "-")).unlink()
            start, error = run("启动系统", expected_status=1)
            self.assertEqual(start, ["installed-deployment"])
            self.assertIn("请恢复已签名发行包", error)
            installed_path.write_text('{"mode":"INVALID"}', encoding="utf-8")
            start, error = run("启动系统", expected_status=1)
            self.assertEqual(start, ["installed-deployment"])
            self.assertIn("离线安装记录无效", error)
            build, _ = run("build")
            self.assertEqual(build, ["release-version"])
            installed_path.unlink()
            start, _ = run("启动系统")
            self.assertEqual(start[:2], ["installed-deployment", "release-version"])
            self.assertIn(f"platform-admin carat-craft-backend:local {digest}", start)

    def test_bash_incompatible_database_preserves_volumes(self):
        """旧库结构失配时报错, 保留数据且不启动应用."""
        bash = os.environ.get("CARATCRAFT_BASH")
        if not bash:
            self.skipTest("Requires CARATCRAFT_BASH")
        command = r"""
ROOT_DIR="$PWD"; eval "$(sed '/^ROOT_DIR=/d; /^if \[\[ \$# -gt 0/,$d' deploy/tools/dev.sh)"
ROOT_DIR="$PWD"
compose() { printf '%s\n' "$*"; }
assert_local_images() { return 0; }
run_environment_tool() { return 0; }
assert_data_volumes() { return 0; }
reset_test_data_volumes() { echo unexpected-reset; }
NO_BUILD=true
docker() { return 1; }
database_query() {
    case "$1" in
        'SELECT TABLE_NAME'*) printf '%s\n' sys_region mall_order mall_user mall_goods CC_SCHEMA_VERSION ;;
        'SELECT version'*) echo 1 ;;
        *'SELECT CONCAT'*) echo sys_user.account_type ;;
        *) return 1 ;;
    esac
}
show_startup_diagnostics() { echo diagnostics; }
start_local_environment
"""
        result = subprocess.run([bash, "-c", command], cwd=ROOT, capture_output=True, text=True, encoding="utf-8")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("sys_user.account_type", result.stderr)
        self.assertEqual(result.stdout.splitlines(), [
            "up --detach --no-recreate --no-build --pull never --wait --wait-timeout 300 mysql redis", "diagnostics"])


if __name__ == "__main__":
    unittest.main()
