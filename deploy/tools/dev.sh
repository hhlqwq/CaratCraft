#!/usr/bin/env bash

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
PROJECT_DIR="$ROOT_DIR"
COMPOSE_FILE="$PROJECT_DIR/deploy/docker-compose.yml"
# 旧目录仍用原凭据, 新安装将本机状态与源码分开.
RUNTIME_DIR="${HOME:?缺少用户目录}/CaratCraft/runtime"
# 已有容器可能仍绑定原目录, 继续使用原凭据.
if [[ ! -e "$RUNTIME_DIR" && -f "$HOME/.caratcraft/runtime/.env" ]]; then
    RUNTIME_DIR="$HOME/.caratcraft/runtime"
fi
EXTRA_COMPOSE=()
if [[ ! -e "$RUNTIME_DIR/.env" && ( -e "$ROOT_DIR/deploy/.env" || -e "$ROOT_DIR/deploy/private/installed.json" ) ]]; then
    RUNTIME_DIR="$ROOT_DIR/deploy"
else
    EXTRA_COMPOSE=(-f "$ROOT_DIR/deploy/runtime.yml")
fi
export CARATCRAFT_RUNTIME_DIR="$RUNTIME_DIR"
ENV_FILE="$RUNTIME_DIR/.env"
ENV_EXAMPLE="$PROJECT_DIR/deploy/.env.example"
source "$ROOT_DIR/deploy/tools/migrations.sh"

unset CARATCRAFT_EMPTY_INSTALL
ACTION="start"
NO_BUILD="false"
PACKAGE_OUTPUT=""
RECOVERY_TASK=""
RESUME_INSTALL=false
LOCAL_OPERATION=""
LOCAL_LOCK_PID=""

# Docker内持续持有同一个文件锁, 标准输入随宿主进程退出关闭, 不使用过期租约放开写入.
acquire_local_operation() {
    [[ -z "$LOCAL_OPERATION" ]] || return 0
    local image=python:3.13.11-slim-bookworm random folder attempt kind owner
    image="$(resolve_image "$image")" || return 1
    for kind in maintenance-data maintenance-control; do
        if owner="$(docker volume inspect --format '{{index .Labels "com.docker.compose.project"}}' "platform-wxshop_$kind" 2>/dev/null)"; then
            [[ "$owner" == platform-wxshop ]] || { echo "维护卷 $kind 归属异常。" >&2; return 1; }
        else
            docker volume create --label com.docker.compose.project=platform-wxshop \
                --label "com.docker.compose.volume=$kind" "platform-wxshop_$kind" >/dev/null || return 1
        fi
    done
    random="$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')"
    LOCAL_OPERATION="${random:0:8}-${random:8:4}-${random:12:4}-${random:16:4}-${random:20:12}"
    folder="/tmp/hailongcodex/$(date +%F)/operation-$LOCAL_OPERATION"
    LOCAL_LOCK_RESULT="$folder/result"
    mkdir -p "$folder"
    mkfifo "$folder/input"
    docker run --rm --interactive --network none \
        --mount type=volume,source=platform-wxshop_maintenance-data,target=/state \
        --mount type=volume,source=platform-wxshop_maintenance-control,target=/control \
        --mount "type=bind,source=$ROOT_DIR/deploy/maintenance/operation_lock.py,target=/operation_lock.py,readonly" \
        "$image" python /operation_lock.py "$LOCAL_OPERATION" "$ACTION" < "$folder/input" > "$folder/result" 2>&1 &
    LOCAL_LOCK_PID=$!
    exec 9>"$folder/input"
    for attempt in {1..100}; do
        if grep -Fxq READY "$folder/result" 2>/dev/null; then echo '已取得完整构建/启动事务维护锁。'; return 0; fi
        if ! kill -0 "$LOCAL_LOCK_PID" 2>/dev/null; then cat "$folder/result" >&2; return 1; fi
        sleep 0.1
    done
    echo '等待维护锁超时, 已停止标准操作。' >&2
    return 1
}

# 在整个标准操作结束后释放锁, 失败启动保留停写标记供同一Start安全续跑.
finish_local_operation() {
    local result=$?
    if [[ "$ACTION" == install && "$result" != 0 ]]; then
        echo '安装未完成。请保留已有文件和数据，稍后再次双击「一键安装」重试。' >&2
    fi
    if [[ -n "$LOCAL_LOCK_PID" ]]; then
        if [[ "$result" == 0 ]]; then printf 'SUCCESS\n' >&9 || true; else printf 'FAILED\n' >&9 || true; fi
        exec 9>&-
        wait "$LOCAL_LOCK_PID" || result=1
        if [[ "$result" == 0 ]] && ! grep -Fxq COMPLETED "$LOCAL_LOCK_RESULT"; then
            echo '系统尚未完成维护收尾，请使用 deploy/tools 下的「启动系统（Mac）」恢复服务。' >&2
            exit 1
        fi
    fi
    if [[ "$ACTION" == install && "$result" == 0 && "${INSTALL_CANCELLED:-false}" != true ]]; then
        echo '安装成功。请打开上方管理台地址登录。'
    fi
    printf '操作耗时：%s 秒\n' "$SECONDS"
    return "$result"
}

# 输出脚本使用方式 / Prints script usage.
usage() {
    echo "用法: bash deploy/tools/dev.sh [configure|build|init-db|upgrade-db|reset-db|start|stop|restart|status|logs|miniapp|diagnose|check-config|repair-config] [--no-build]"
    echo "小程序开发地址: bash deploy/tools/dev.sh miniapp [--watch-network | --lan | --ip 地址 | --loopback]"
}

# 校验 Docker Engine 和 Compose / Validates Docker Engine and Compose.
assert_docker_ready() {
    command -v docker >/dev/null 2>&1 || {
        echo "未检测到 Docker。macOS 请安装 Docker Desktop，Ubuntu 请安装 Docker Engine 和 Compose Plugin。"
        exit 1
    }
    docker compose version >/dev/null
    docker info >/dev/null || {
        echo "Docker 服务未运行，请先启动 Docker。"
        exit 1
    }
}

# 仅在需要写入配置时创建用户私有目录.
prepare_runtime_directory() {
    [[ ! -L "$RUNTIME_DIR" ]] || { echo '运行目录不能使用链接。' >&2; return 1; }
    (umask 077 && mkdir -p "$RUNTIME_DIR")
}

# 创建本地环境变量文件 / Creates the local environment file.
initialize_environment() {
    run_environment_tool configure
}

# 先查两个来源的本地镜像, 再按国内优先顺序下载.
resolve_image() {
    local name="$1" source mirror="m.daocloud.io/docker.io/library/$1"
    for source in "$mirror" "$name"; do
        if docker image inspect "$source" >/dev/null 2>&1; then echo "$source"; return 0; fi
    done
    for source in "$mirror" "$name" "$mirror"; do
        if docker pull "$source" >&2; then echo "$source"; return 0; fi
        echo '下载中断，正在尝试其他下载地址。' >&2
    done
    echo '所需文件下载失败，稍后再次双击安装即可重试。' >&2
    return 1
}

# 使用现有前端基础镜像运行维护工具, 宿主只需要Docker和Shell.
run_environment_tool() {
    # 读取公开版本只依赖源码, 首次构建无需挂载用户目录.
    local runtime_args=()
    if [[ "$1" != release-version ]]; then
        prepare_runtime_directory || return 1
        runtime_args=(--volume "$RUNTIME_DIR:/runtime" --env CARATCRAFT_TOOL_RUNTIME=/runtime)
    fi
    local image=m.daocloud.io/docker.io/library/node:24-alpine
    local tool_user="$(id -u):$(id -g)"
    if [[ "$1" == configure || "$1" == provision-maintenance ]]; then tool_user=0:0; fi
    image="$(resolve_image "${image##*/}")" || return 1
    docker run --rm --network none --user "$tool_user" \
        --mount "type=bind,source=$ROOT_DIR,target=/workspace" ${runtime_args[@]+"${runtime_args[@]}"} --workdir /workspace \
        --env CARATCRAFT_TOOL_UID="$(id -u)" --env CARATCRAFT_TOOL_GID="$(id -g)" \
        --env CARATCRAFT_CONTAINER_TOOL=1 "$image" node tools/maintenance/dev-env.cjs "$@"
}

# 在宿主机解析有效 IPv4, 容器中的网卡只反映 Docker 自己的网络.
detect_developer_lan() {
    local interface address
    local private_ipv4='^(10\.[0-9]+|192\.168|172\.(1[6-9]|2[0-9]|3[01]))\.[0-9]+\.[0-9]+$'
    case "$(uname -s)" in
        Darwin)
            interface="$(route -n get default 2>/dev/null | awk '/interface:/{print $2; exit}')"
            if [[ "$interface" == en[0-9]* ]]; then
                address="$(ipconfig getifaddr "$interface" 2>/dev/null || true)"
            fi
            if [[ ! "${address:-}" =~ $private_ipv4 ]]; then
                # VPN 接管默认路由时, 仅在一张活动物理网卡有私有地址时回退.
                local candidate candidate_ip
                address=''
                for candidate in $(ifconfig -l); do
                    [[ "$candidate" == en[0-9]* ]] || continue
                    ifconfig "$candidate" | awk '/status: active/{found=1} END{exit !found}' || continue
                    candidate_ip="$(ipconfig getifaddr "$candidate" 2>/dev/null || true)"
                    [[ "$candidate_ip" =~ $private_ipv4 ]] || continue
                    if [[ -n "$address" ]]; then
                        echo '发现多张活动网卡。请用 --ip 指定手机同网的 IPv4。' >&2
                        return 1
                    fi
                    interface="$candidate"
                    address="$candidate_ip"
                done
            fi
            ;;
        Linux)
            local route_info
            route_info="$(ip -4 route get 1.1.1.1 2>/dev/null || true)"
            interface="$(awk '{for(i=1;i<NF;i++) if($i=="dev"){print $(i+1);exit}}' <<< "$route_info")"
            address="$(awk '{for(i=1;i<NF;i++) if($i=="src"){print $(i+1);exit}}' <<< "$route_info")"
            ;;
    esac
    case "${interface:-}" in
        ''|lo|utun*|tun*|tap*|wg*|docker*|veth*|tailscale*) address='' ;;
    esac
    if [[ -z "${address:-}" ]]; then
        echo '未找到直连的局域网网卡。可用 --ip 显式指定手机同网的 IPv4。' >&2
        return 1
    fi
    echo "开发网卡：$interface ($address)" >&2
    printf '%s\n' "$address"
}

# 开发会话中只刷新仓库内的非秘密网卡快照, 不修改部署或小程序配置.
watch_developer_network() (
    set -e
    local output="$ROOT_DIR/deploy/.miniapp-host-network.json" address temporary=''
    local managed="${1:-false}" started="$(date +%s)" unavailable=0 ready
    if [[ -L "$ROOT_DIR/deploy" || -L "$output" ]]; then
        echo '本机网络快照路径异常，已停止。' >&2
        exit 1
    fi
    umask 077
    trap '[[ -z "$temporary" ]] || rm -f "$temporary"' EXIT
    trap 'exit 0' INT TERM
    echo '正在识别开发电脑网卡。保持此窗口打开，超级管理员可在后台切换小程序调试地址。按 Ctrl+C 结束。'
    while true; do
        if [[ "$managed" == true ]]; then
            (( $(date +%s) - started < 43200 )) || break
            ready="$(docker inspect --format '{{.State.Running}} {{index .Config.Labels "com.docker.compose.project"}}' platform-nginx 2>/dev/null || true)"
            if [[ "$ready" != 'true platform-wxshop' ]]; then
                unavailable=$((unavailable + 1))
                (( unavailable < 3 )) || break
                sleep 8
                continue
            fi
            unavailable=0
        fi
        address="$(detect_developer_lan 2>/dev/null || true)"
        if [[ ! "$address" =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}$ ]]; then address=''; fi
        temporary="$(mktemp "$output.XXXXXX")"
        printf '{"address":"%s","observedAt":%s}\n' "$address" "$(date +%s)" > "$temporary"
        mv -f "$temporary" "$output"
        temporary=''
        sleep 8
    done
)

# 本地启动成功时开启短效快照, 浏览器首次关联目录后即可读取.
start_developer_network() {
    local snapshot="$ROOT_DIR/deploy/.miniapp-host-network.json" observed now
    grep -Eq '^CARATCRAFT_ENV=(local|lan)[[:space:]]*$' "$ENV_FILE" || return 0
    now="$(date +%s)"
    if [[ -f "$snapshot" && ! -L "$snapshot" ]]; then
        observed="$(sed -n 's/.*"observedAt":[[:space:]]*\([0-9]\{1,12\}\).*/\1/p' "$snapshot" | head -n 1)"
        if [[ -n "$observed" ]] && (( now >= observed && now - observed <= 12 )); then return 0; fi
    fi
    nohup bash "$ROOT_DIR/deploy/tools/dev.sh" miniapp --watch-network-session </dev/null >/dev/null 2>&1 &
}

# 仅完全没有本项目卷和容器时允许首次初始化, 部分状态停止并保留现场.
prepare_local_start() {
    local resources all_volumes all_containers kind owner found=0
    all_volumes="$(docker volume ls --format '{{.Name}}')" || return 1
    all_containers="$(docker container ls -a --format '{{.Names}}')" || return 1
    resources="$(docker container ls -aq --filter label=com.docker.compose.project=platform-wxshop)" || return 1
    [[ ! -e "$RUNTIME_DIR/.initializing" && ! -L "$RUNTIME_DIR/.initializing" ]] || {
        echo '检测到未完成的首次初始化 运行目录的 .initializing, 请核对日志与数据后人工恢复。' >&2; return 1;
    }
    for kind in mysql-data redis-data upload-data; do
        if grep -Fxq "platform-wxshop_$kind" <<< "$all_volumes"; then
            owner="$(docker volume inspect --format '{{index .Labels "com.docker.compose.project"}}' "platform-wxshop_$kind")" || return 1
            [[ "$owner" == platform-wxshop ]] || { echo "数据卷 $kind 归属异常。" >&2; return 1; }
            found=$((found + 1))
        fi
    done
    if [[ -e "$RUNTIME_DIR/.initialized" && "$found" != 3 ]]; then
        echo '检测到已初始化记录但持久卷缺失, 请恢复数据卷, 不会自动重新建库。' >&2
        return 1
    fi
    if [[ "$found" == 0 && -z "$resources" ]] &&
        ! grep -Eq '^platform-(mysql|redis|admin|api|nginx)$' <<< "$all_containers"; then
        if [[ -e "$ENV_FILE" && ( ! -f "$RUNTIME_DIR/secrets/platform-bootstrap.txt" ||
            ! -f "$RUNTIME_DIR/secrets/platform-bootstrap.runtime.txt" ) ]]; then
            echo '已有配置但无持久卷且缺少首次引导文件, 请核对是否丢失数据, 停止自动建库。' >&2
            return 1
        fi
        FRESH_ENVIRONMENT=true
        initialize_environment || return 1
    elif [[ "$found" == 3 && -f "$ENV_FILE" ]]; then
        FRESH_ENVIRONMENT=false
    else
        echo '配置丢失、数据卷不完整或存在残留容器, 已停止自动初始化。请恢复原配置并核对三只持久卷。' >&2
        return 1
    fi
}

# 读取公开启动规则, 汇总出错项, 不记录配置值.
assert_startup_configuration() {
    run_environment_tool check-config
}

# 清除继承的 Compose 同名变量, 仅从指定的配置文件取值.
clear_compose_overrides() {
    local key
    export CARATCRAFT_DB_INIT=false
    while IFS= read -r key; do
        unset "$key"
    done < <(sed -n 's/^\([A-Z][A-Z0-9_]*\)=.*/\1/p' "$ENV_EXAMPLE")
}

# 检查仓库盘可用空间, 端口冲突由 Compose 返回具体占用端口.
assert_host_disk() {
    local available
    available="$(df -Pk "$ROOT_DIR" | awk 'NR==2 {print $4}')"
    [[ "$available" =~ ^[0-9]+$ && "$available" -ge 2097152 ]] || { echo '仓库所在磁盘剩余空间不足 2 GiB。'; return 1; }
}

# 记录当前源码的 Git 提交, 离线源码包明确标记 archive.
set_git_revision() {
    BUILD_GIT_SHA=archive
    if [[ -e "$ROOT_DIR/.git" ]] && command -v git >/dev/null 2>&1; then
        local sha
        if sha="$(git -C "$ROOT_DIR" rev-parse --verify HEAD)" && [[ "$sha" =~ ^[0-9a-f]{40}$ ]]; then
            BUILD_GIT_SHA="$sha"
        fi
    fi
    export BUILD_GIT_SHA
    echo "Git: $BUILD_GIT_SHA"
}

# 收集唯一清单中的构建输入, 拒绝链接且排除缓存及私人配置.
build_source_files() {
    local item="$1" name child
    [[ ! -L "$item" ]] || { echo "构建输入不允许链接: $item" >&2; return 1; }
    if [[ -d "$item" ]]; then
        while IFS= read -r -d '' child; do
            [[ ! -L "$child" ]] || { echo "构建输入不允许链接: $child" >&2; return 1; }
            name="${child##*/}"
            case "$name" in
                application-local*|environment.local.js|project.config.json|project.private.config.json|.env|.env.*|*.log|*.tmp|*.key|*.pem|*.p12)
                    [[ "$child" == "$ENV_EXAMPLE" ]] || continue ;;
            esac
            printf '%s\n' "${child#"$ROOT_DIR/"}"
        done < <(find "$item" \( -type d \( -name node_modules -o -name target -o -name dist -o -name .git -o -name .idea -o -name .vscode -o -name .vite -o -name .cache -o -name coverage -o -name .tools -o -name .pnpm-store -o -name __pycache__ \) \) -prune -o \( -type f -o -type l \) -print0)
    else
        [[ -f "$item" ]] || { echo "构建输入缺失: $item" >&2; return 1; }
        printf '%s\n' "${item#"$ROOT_DIR/"}"
    fi
}

# 根据输入路径和文件摘要计算源码标识, 不依赖Git元数据.
build_revision() {
    local scope="$1" entry files name manifest
    files="$(while IFS= read -r entry || [[ -n "$entry" ]]; do
        entry="${entry%$'\r'}"
        [[ "$entry" == "$scope "* ]] || continue
        build_source_files "$ROOT_DIR/${entry#* }" || exit 1
    done < "$ROOT_DIR/deploy/build-inputs.txt")" || return 1
    [[ -n "$files" ]] || return 1
    files="$(printf '%s\n' "$files" | LC_ALL=C sort -u)"
    manifest="$(while IFS= read -r name; do
        printf '%s\0' "$ROOT_DIR/$name"
    done <<< "$files" | if command -v sha256sum >/dev/null 2>&1; then
        xargs -0 sha256sum
    else
        xargs -0 shasum -a 256
    fi | awk -v root="$ROOT_DIR/" '{print substr($0, 67 + length(root)) ":" toupper(substr($0, 1, 64))}')" || return 1
    printf '%s\n' "$manifest" | sha256_file | tr 'A-F' 'a-f'
}

# Build和Release始终使用源码标签、发行版本及各镜像的构建输入摘要.
set_build_revisions() {
    OFFLINE_INSTALL=false
    export CARATCRAFT_BACKEND_IMAGE=carat-craft-backend:local
    export CARATCRAFT_ADMIN_UI_IMAGE=carat-craft-admin-ui:local
    export CARATCRAFT_MAINTENANCE_IMAGE=carat-craft-maintenance:local
    BUILD_RELEASE_VERSION="$(run_environment_tool release-version)" || return 1
    MAINTENANCE_BUILD_REVISION="$(build_revision maintenance)" || return 1
    BACKEND_BUILD_REVISION="$(build_revision backend)" || return 1
    ADMIN_UI_BUILD_REVISION="$(build_revision admin-ui)" || return 1
    export BUILD_RELEASE_VERSION BACKEND_BUILD_REVISION ADMIN_UI_BUILD_REVISION MAINTENANCE_BUILD_REVISION
}

# Start及恢复后的启动优先使用经过验证的离线镜像ID, 普通源码环境仍按需构建.
set_start_revisions() {
    local installed
    installed="$(run_environment_tool installed-deployment)" || return 1
    if [[ -z "$installed" ]]; then
        set_build_revisions
        return $?
    fi
    local rows=() line
    while IFS= read -r line; do rows+=("$line"); done <<< "$installed"
    [[ "${#rows[@]}" == 3 ]] || { echo '离线安装镜像记录无效。' >&2; return 1; }
    read -r CARATCRAFT_BACKEND_IMAGE BACKEND_BUILD_REVISION <<< "${rows[0]}"
    read -r CARATCRAFT_ADMIN_UI_IMAGE ADMIN_UI_BUILD_REVISION <<< "${rows[1]}"
    read -r CARATCRAFT_MAINTENANCE_IMAGE MAINTENANCE_BUILD_REVISION <<< "${rows[2]}"
    export CARATCRAFT_BACKEND_IMAGE CARATCRAFT_ADMIN_UI_IMAGE CARATCRAFT_MAINTENANCE_IMAGE
    export BACKEND_BUILD_REVISION ADMIN_UI_BUILD_REVISION
    export MAINTENANCE_BUILD_REVISION
    unset BUILD_RELEASE_VERSION
    OFFLINE_INSTALL=true
}

# 源码镜像同时核对摘要和版本, 离线镜像按安装记录的ID及摘要校验.
local_image_matches() {
    local image="$1" expected="$2" metadata
    if [[ -z "$expected" ]]; then
        docker image inspect "$image" >/dev/null 2>&1
    elif [[ "${OFFLINE_INSTALL:-false}" == true ]]; then
        metadata="$(docker image inspect --format '{{index .Config.Labels "io.caratcraft.source-digest"}}' "$image" 2>/dev/null)" &&
            [[ "$metadata" == "$expected" ]]
    else
        metadata="$(docker image inspect --format '{{index .Config.Labels "io.caratcraft.source-digest"}} {{index .Config.Labels "org.opencontainers.image.version"}}' "$image" 2>/dev/null)" &&
            [[ "$metadata" == "$expected $BUILD_RELEASE_VERSION" ]]
    fi
}

# 动态选择需要构建的镜像, 不启动服务.
build_local_environment() {
    local service image expected source
    while read -r service image expected; do
        if local_image_matches "$image" "$expected"; then
            echo "复用镜像 $image, 构建输入未变更。"
            continue
        fi
        if [[ "${OFFLINE_INSTALL:-false}" == true && -n "$expected" ]]; then
            echo "离线安装镜像缺失或不符, 请恢复已签名发行包, 不会编译旧源码。" >&2; return 1
        fi
        if [[ -z "$expected" ]]; then
            source="$(resolve_image "${image##*/}")" || return 1
            if [[ "$source" != "$image" ]]; then docker tag "$source" "$image" || return 1; fi
        else
            if ! compose build "$service"; then
                echo '正在复用已有进度并切换下载地址重试。'
                compose build --build-arg BASE_LIBRARY=docker.io/library --build-arg PYTHON_LIBRARY=docker.io/library "$service" || return 1
            fi
        fi
    done < <(local_images)
    if [[ -n "$PACKAGE_OUTPUT" ]]; then
        echo '发行镜像准备完成, 正在生成签名发行包。'
    else
        echo "镜像准备完成。"
    fi
}

# 人工确认后只删除已核对归属的固定项目数据库和缓存卷.
reset_test_data_volumes() {
    local confirmation volume
    assert_data_volumes || return 1
    echo "仅重建本项目MySQL及Redis开发数据, 上传卷保留。"
    read -r -p "输入 RESET_DATA 确认重建开发库和缓存: " confirmation
    [[ "$confirmation" == RESET_DATA ]] || { echo "已取消数据重置"; return 1; }
    compose down --remove-orphans || return 1
    for volume in platform-wxshop_mysql-data platform-wxshop_redis-data; do
        docker volume rm "$volume" || return 1
    done
}

# 执行统一的 Compose 命令 / Runs a unified Compose command.
compose() {
    if [[ -n "$LOCAL_OPERATION" && ( "$1" == exec || "$1" == run ) ]]; then
        local command="$1"
        shift
        docker compose -p platform-wxshop --env-file "$ENV_FILE" -f "$COMPOSE_FILE" ${EXTRA_COMPOSE[@]+"${EXTRA_COMPOSE[@]}"} "$command" \
            --env "CARATCRAFT_LOCAL_OPERATION=$LOCAL_OPERATION" "$@"
        return $?
    fi
    docker compose -p platform-wxshop --env-file "$ENV_FILE" -f "$COMPOSE_FILE" ${EXTRA_COMPOSE[@]+"${EXTRA_COMPOSE[@]}"} "$@"
}

# 两个Java服务共用同一镜像, 只选一个服务构建.
local_images() {
    printf '%s\n' \
        'mysql m.daocloud.io/docker.io/library/mysql:8.0.36' \
        'redis m.daocloud.io/docker.io/library/redis:7.2-alpine' \
        "platform-admin ${CARATCRAFT_BACKEND_IMAGE:-carat-craft-backend:local} $BACKEND_BUILD_REVISION" \
        "nginx ${CARATCRAFT_ADMIN_UI_IMAGE:-carat-craft-admin-ui:local} $ADMIN_UI_BUILD_REVISION" \
        "maintenance ${CARATCRAFT_MAINTENANCE_IMAGE:-carat-craft-maintenance:local} $MAINTENANCE_BUILD_REVISION"
}

# 按构建输入摘要校验运行镜像, Git提交仅用于追溯.
assert_local_images() {
    local service image expected source
    while read -r service image expected; do
        if local_image_matches "$image" "$expected"; then continue; fi
        if [[ "${OFFLINE_INSTALL:-false}" == true && -n "$expected" ]]; then
            echo "离线安装镜像 $image 缺失或不符, 请恢复已签名发行包。" >&2
        else
            echo "镜像 $image 缺失或与构建输入、版本不符, 请先执行 bash deploy/tools/dev.sh build。" >&2
        fi
        return 1
    done < <(local_images)
}

# 使用数据库容器自身凭据查询结构, 不输出密码或业务行.
database_query() {
    local output result=0
    if [[ "${2:-root}" == application ]]; then
        output="$(compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" --default-character-set=utf8mb4 --batch --skip-column-names "$MYSQL_DATABASE" "$@"' sh "--execute=$1" 2>&1)" || result=$?
    else
        output="$(compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --default-character-set=utf8mb4 --batch --skip-column-names "$MYSQL_DATABASE" "$@"' sh "--execute=$1" 2>&1)" || result=$?
    fi
    if [[ "$result" != 0 ]]; then
        printf '%s\n' "$output" >&2
        return 1
    fi
    printf '%s\n' "$output"
}

# 核对唯一完整初始化版本, 遇空库或旧结构停止.
assert_database_schema() {
    local version
    version="$(database_query 'SELECT version FROM CC_SCHEMA_VERSION WHERE id=1;')" || return $?
    case "$version" in
        1) return 0 ;;
        ''|0) echo '本地开发库尚未完成当前完整初始化。'; return 1 ;;
        *) echo '未知数据库结构版本, 停止启动。'; return 1 ;;
    esac
}

# 在应用启动前识别部分初始化及未完成初始化的旧数据库.
assert_database_ready() {
    local tables name version
    tables="$(database_query "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('sys_region','mall_order','mall_user','mall_goods','CC_SCHEMA_VERSION');")" || return $?
    for name in sys_region mall_order mall_user mall_goods CC_SCHEMA_VERSION; do
        if ! grep -Fxq "$name" <<< "$tables"; then
            echo "本地开发库不是当前结构, 缺少${name}。"
            return 1
        fi
    done
    assert_database_schema || return $?
    local missing tiers
    missing="$(database_query "$(cat "$ROOT_DIR/deploy/schema-preflight.sql")")" || return $?
    if [[ "$missing" == *sys_user.account_type* ]]; then
        echo '旧版账号库需先备份并按维护文档迁移账号。仅需清空内测数据时，请使用「一键安装（Mac）」。' >&2
    fi
    if [[ -n "$missing" ]]; then
        printf '本地库缺少必需字段, 请参照项目维护文档备份并执行对应增量, 数据卷已保留:\n%s\n' "$missing" >&2
        return 1
    fi
    tiers="$(database_query "SELECT IF(EXISTS(SELECT 1 FROM SYS_USER WHERE USER_ID='1' AND ACCOUNT_TYPE='PLATFORM_ADMIN') AND NOT EXISTS(SELECT 1 FROM SYS_USER WHERE ACCOUNT_TYPE IS NULL OR (USER_ID<>'1' AND ACCOUNT_TYPE NOT IN ('MERCHANT_ADMIN','EMPLOYEE'))),1,0);")" || return $?
    [[ "$tiers" == 1 ]] || { echo '本地库的账号层级尚未完成迁移, 停止应用启动。' >&2; return 1; }
    version="$(database_query "SELECT 1;" application)" || return $?
    [[ "$version" == 1 ]] || return 1
}

# 在同一MySQL连接内完成加锁、校验与幂等迁移.
apply_automatic_migrations() {
    local snapshot completed batch output
    snapshot="$(cat "$ROOT_DIR/database/upgrade/local/snapshot.sql")" || return 1
    completed="$(database_query "$snapshot")" || return 1
    if [[ "${1:-}" != baseline ]]; then
        local id pending=false
        while read -r id; do
            id="${id/ /-}"
            grep -Fxq "$id" <<< "$completed" || pending=true
        done < "$ROOT_DIR/database/upgrade/local/manifest.txt"
        if [[ "$pending" == true ]]; then
            compose exec -T maintenance python /app/server.py backup-startup || return 1
        fi
    fi
    batch="$(migration_batch "$completed" "${1:-}")" || return 1
    output="$(database_query "$batch")" || { echo '安全结构增量失败，请核对迁移编号和数据库结构。' >&2; return 1; }
    while IFS= read -r line; do
        case "$line" in
            *': verified') printf '数据库迁移 %s：已应用，指纹核对通过\n' "${line%:*}" ;;
            *': baseline') printf '数据库迁移 %s：结构已齐全，已登记\n' "${line%:*}" ;;
            *': applying') printf '数据库迁移 %s：增量已执行并核对结构\n' "${line%:*}" ;;
        esac
    done <<< "$output"
}

# 输出有限的容器状态和健康检查结果, 保留启动失败退出码.
show_startup_diagnostics() {
    compose ps --all || true
    local name
    for name in platform-admin platform-api; do
        docker inspect --format '{{json .State.Health}}' "$name" 2>/dev/null || true
    done
    echo "日志: bash deploy/tools/dev.sh logs。请按实际失败阶段排查本地开发环境。"
}

# 核对卷的存在及归属, 标准启动只接受已有卷.
assert_data_volumes() {
    local kind metadata
    for kind in mysql-data redis-data; do
        if metadata="$(docker volume inspect --format '{{index .Labels "com.docker.compose.project"}}' "platform-wxshop_$kind" 2>/dev/null)"; then
            if [[ "${1:-existing}" == new || "$metadata" != platform-wxshop ]]; then
                echo "数据卷 $kind 已存在或归属不匹配。"; return 1
            fi
        elif [[ "${1:-existing}" != new ]]; then
            echo "缺少数据卷 $kind, 新环境请先执行 init-db。"; return 1
        fi
    done
}

# 独立初始化新数据卷, 已有卷全部保留.
initialize_local_database() {
    local result=0
    if [[ "${RESUME_INSTALL:-false}" == true ]]; then
        assert_data_volumes || return 1
    else
        assert_data_volumes new || return 1
    fi
    CARATCRAFT_DB_INIT=true compose up --detach --no-build --pull never --wait --wait-timeout 300 mysql redis || result=$?
    if [[ "$result" == 0 ]]; then
        assert_database_ready && apply_automatic_migrations baseline || result=$?
    fi
    # 只移除本次初始化容器, 保留数据库卷和初始化结果.
    compose rm --stop --force mysql
    return "$result"
}

# 只执行已选择的增量 SQL, 不代替备份和归属预检.
upgrade_local_database() {
    local confirmation
    case "$UPGRADE" in admin-jobs|staff-password) ;; *) echo '请选择 admin-jobs 或 staff-password。'; return 1 ;; esac
    assert_data_volumes
    read -r -p "核对目标库及备份后, 输入 UPGRADE_DB 执行 $UPGRADE: " confirmation
    [[ "$confirmation" == UPGRADE_DB ]] || { echo '已取消数据库升级。'; return 1; }
    compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --default-character-set=utf8mb4 -uroot "$MYSQL_DATABASE"' < "$ROOT_DIR/database/upgrade/$UPGRADE/apply.sql"
}

# 验证镜像、数据服务和运行版本, 遇到任何错误时保留数据卷.
start_local_environment() {
    local service expected
    if [[ "${FRESH_ENVIRONMENT:-false}" == true && "$RESUME_INSTALL" != true ]]; then
        assert_data_volumes new || return 1
    else
        assert_data_volumes || return 1
    fi
    if [[ -n "$RECOVERY_TASK" ]]; then
        compose run --rm --no-deps --pull never maintenance python /app/server.py request-recovery "$RECOVERY_TASK" || return 1
        compose run --rm --no-deps --pull never maintenance python /app/server.py wait-recovery "$RECOVERY_TASK" || return 1
        # 恢复可能重写离线安装指针, 重新读取镜像身份后再执行正常启动.
        set_start_revisions || return 1
        acquire_local_operation || return 1
    fi
    if docker container inspect platform-maintenance >/dev/null 2>&1; then
        compose run --rm --no-deps --pull never maintenance python /app/server.py guard || return 1
    fi
    if [[ "$NO_BUILD" != true ]]; then build_local_environment || return $?; fi
    assert_local_images || return $?
    run_environment_tool provision-maintenance || return 1
    if [[ "${FRESH_ENVIRONMENT:-false}" == true ]]; then
        mkdir -p "$RUNTIME_DIR/.initializing" || return 1
        echo '首次初始化MySQL及Redis, 正在等待完整结构和种子...'
        initialize_local_database || return 1
    fi
    if ! compose up --detach --no-recreate --no-build --pull never --wait --wait-timeout 300 mysql redis ||
        ! assert_database_ready; then
        show_startup_diagnostics
        return 1
    fi
    compose up --detach --no-deps --no-build --pull never --wait --wait-timeout 120 maintenance || return 1
    compose exec -T maintenance python /app/server.py guard || return 1
    compose exec -T maintenance python /app/server.py repair-permissions || return 1
    if [[ "${OFFLINE_INSTALL:-false}" == true ]]; then
        compose exec -T maintenance python /app/server.py verify-installed || return 1
    else
        apply_automatic_migrations || return 1
    fi
    if [[ "$ACTION" == restart ]]; then compose restart platform-admin platform-api nginx; fi
    if ! compose up --detach --no-deps --no-build --pull never --wait --wait-timeout 300 platform-admin platform-api nginx; then
        show_startup_diagnostics
        return 1
    fi

    local image actual expected_id
    for service in platform-admin platform-api platform-nginx; do
        image=${CARATCRAFT_BACKEND_IMAGE:-carat-craft-backend:local}
        expected="$BACKEND_BUILD_REVISION"
        if [[ "$service" == platform-nginx ]]; then
            image=${CARATCRAFT_ADMIN_UI_IMAGE:-carat-craft-admin-ui:local}
            expected="$ADMIN_UI_BUILD_REVISION"
        fi
        expected_id="$(docker image inspect --format '{{.Id}}' "$image")" || return 1
        actual="$(docker container inspect --format '{{.Image}} {{index .Config.Labels "io.caratcraft.source-digest"}} {{.State.Health.Status}}' "$service")" || return 1
        if [[ "$actual" != "$expected_id $expected healthy" ]]; then
            echo "$service 的运行镜像或健康状态不符合预期。" >&2
            return 1
        fi
        echo "${service}：镜像一致，健康"
    done
    if ! docker exec platform-nginx sh -ec '
        wget -q -T 5 -t 1 -O /dev/null http://127.0.0.1/
        status=$(wget -S -T 5 -t 1 -O /dev/null http://127.0.0.1/platform-framework/ 2>&1) || :
        case $status in *401\ Unauthorized*) ;; *) exit 1;; esac
        api=$(wget -q -T 5 -t 1 -O - http://127.0.0.1/platform-framework-api/)
        case $api in *platform-framework-api/doc.html) ;; *) exit 1;; esac'; then
        echo 'Nginx 静态入口、后台根路径或 API 根路径探测失败。' >&2
        return 1
    fi
    echo '代理验证通过：管理台、后台与 API 根路径。'
    compose exec -T maintenance python /app/server.py record-install || return 1
    mkdir -p "$RUNTIME_DIR/.initialized" || return 1
    if [[ "${FRESH_ENVIRONMENT:-false}" == true ]]; then
        rmdir "$RUNTIME_DIR/.initializing" || return 1
        echo "超管账号 admin 的临时密码位于 $RUNTIME_DIR/secrets/platform-bootstrap.txt, 请在30分钟内登录并设置新密码。"
    fi
    show_access_info
    run_environment_tool prepare-miniapp || echo "小程序配置未生成，请检查项目目录是否允许写入。" >&2
}

# 宿主仅执行Docker只读查询, 配置诊断在Node容器内完成, 不挂载Docker给配置工具.
system_diagnostics() {
    local service
    for service in platform-admin platform-api platform-nginx platform-maintenance; do
        docker inspect --format '{{.Name}} 镜像={{.Image}} 健康={{if .State.Health}}{{.State.Health.Status}}{{end}} 来源={{index .Config.Labels "io.caratcraft.source-digest"}}' "$service" || return 1
    done
    compose exec -T mysql sh -ec 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" -Nse "SELECT VERSION FROM CC_SCHEMA_VERSION WHERE ID=1"' || return 1
    compose exec -T redis sh -ec 'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli ping' || return 1
    docker exec platform-nginx sh -ec 'nginx -T 2>/dev/null | grep -E "upstream|proxy_pass"; wget -q -O /dev/null http://127.0.0.1/' || return 1
    compose exec -T maintenance python /app/server.py diagnose || return 1
}

# 输出本地访问地址 / Prints local access URLs.
show_access_info() {
    local port
    port="$(sed -n 's/^NGINX_PORT=//p' "$ENV_FILE" | tail -n 1)"
    port="${port:-8888}"
    echo
    echo "CaratCraft 已启动:"
    echo "  管理台: http://localhost:$port"
    if [[ "$ACTION" == install ]]; then
        echo "请自行在浏览器打开上面的管理台地址。"
        return 0
    fi
    echo "  后台接口: http://localhost:$port/platform-framework"
    echo "  商城接口: http://localhost:$port/platform-framework-api"
}

if [[ $# -gt 0 && "$1" != --* ]]; then
    ACTION="$1"
    shift
fi

UPGRADE=""
if [[ "$ACTION" == upgrade-db && $# -gt 0 && "$1" != --* ]]; then
    UPGRADE="$1"
    shift
fi

while [[ $# -gt 0 ]]; do
    case "$1" in
        --no-build) NO_BUILD="true" ;;
        --watch-network) [[ "$ACTION" == miniapp ]] || exit 1; WATCH_MINIAPP_NETWORK=true ;;
        --watch-network-session) [[ "$ACTION" == miniapp ]] || exit 1; WATCH_MINIAPP_NETWORK=true; MANAGED_NETWORK=true ;;
        --lan) [[ "$ACTION" == miniapp ]] || exit 1; MINIAPP_NETWORK=lan ;;
        --loopback) [[ "$ACTION" == miniapp ]] || exit 1; MINIAPP_NETWORK=loopback ;;
        --ip) [[ "$ACTION" == miniapp ]] || exit 1; shift; MINIAPP_NETWORK=lan; MINIAPP_IP="${1:?请提供局域网 IPv4}" ;;
        --recover-failed-task) shift; RECOVERY_TASK="${1:?缺少失败任务标识}" ;;
        --package) shift; PACKAGE_OUTPUT="${1:?缺少发行包输出路径}" ;;
        -h|--help) usage; exit 0 ;;
        *) echo "未知参数: $1"; usage; exit 1 ;;
    esac
    shift
done

if [[ "${WATCH_MINIAPP_NETWORK:-false}" == true ]]; then
    [[ -z "${MINIAPP_NETWORK:-}" ]] || { echo '--watch-network 需单独使用。'; exit 1; }
    watch_developer_network "${MANAGED_NETWORK:-false}"
    exit
fi

if [[ "$ACTION" == install && ( -n "$PACKAGE_OUTPUT" || -n "$RECOVERY_TASK" || "$NO_BUILD" == true ) ]]; then
    echo '全新安装不能同时打包、恢复任务或跳过构建。' >&2
    exit 1
fi

case "$ACTION" in
    configure|miniapp|diagnose|check-config|repair-config)
        assert_docker_ready
        if [[ "$ACTION" == diagnose && -f "$ENV_FILE" ]]; then compose ps --all; fi
        if [[ "$ACTION" == miniapp && "${MINIAPP_NETWORK:-}" == lan ]]; then
            MINIAPP_IP="${MINIAPP_IP:-$(detect_developer_lan)}" || exit 1
            run_environment_tool miniapp lan "$MINIAPP_IP"
        elif [[ "$ACTION" == miniapp && "${MINIAPP_NETWORK:-}" == loopback ]]; then
            run_environment_tool miniapp loopback
        else
            run_environment_tool "$ACTION"
        fi
        if [[ "$ACTION" == diagnose ]]; then system_diagnostics; fi
        exit ;;
    build|install|start|stop|restart|status|logs|init-db|upgrade-db|reset-db) ;;
    *) echo "未知操作: $ACTION"; usage; exit 1 ;;
esac
if [[ "$ACTION" == build && "$NO_BUILD" == true ]]; then
    echo "build不能与--no-build同时使用。"; exit 1
fi
if [[ "$ACTION" == install || "$ACTION" == build || "$ACTION" == start || "$ACTION" == restart ]]; then
    SECONDS=0
    trap finish_local_operation EXIT
fi
assert_docker_ready
# 先核对当前引擎的项目资源, 旧文件不能单独证明系统仍在运行.
if [[ "$ACTION" == install ]]; then
    project_ids="$(docker ps -aq --filter label=com.docker.compose.project=platform-wxshop)"
    project_volumes="$(docker volume ls --format '{{.Name}}')"
    if [[ -z "$project_ids" ]] && ! grep -Eq '^platform-wxshop_(mysql-data|redis-data|upload-data|maintenance-data|maintenance-control)$' <<< "$project_volumes"; then
        RUNTIME_DIR="$HOME/CaratCraft/runtime"
        export CARATCRAFT_RUNTIME_DIR="$RUNTIME_DIR"
        EXTRA_COMPOSE=(-f "$ROOT_DIR/deploy/runtime.yml")
        export CARATCRAFT_EMPTY_INSTALL=1
        echo 'Docker 中没有旧环境，将全新安装。'
    elif [[ -e "$RUNTIME_DIR/private/installed.json" ]]; then
        echo 'Docker 中仍有本项目资源，已保护旧发行版。升级请打开平台「版本与更新」。' >&2
        exit 1
    fi
    prepare_runtime_directory
    echo "本机配置目录：$RUNTIME_DIR"
fi
clear_compose_overrides
if [[ "$ACTION" == install || "$ACTION" == build || ( ( "$ACTION" == start || "$ACTION" == restart ) && -z "$RECOVERY_TASK" ) ]]; then
    acquire_local_operation
fi
if [[ "$ACTION" == build || "$ACTION" == install ]]; then
    ENV_FILE="$ENV_EXAMPLE"
    assert_host_disk
    set_build_revisions
    set_git_revision
    build_local_environment
    if [[ "$ACTION" == install ]]; then
        assert_local_images
        docker run --rm -it --network none --pull never \
            --mount type=bind,source=/var/run/docker.sock,target=/var/run/docker.sock \
            --mount type=volume,source=platform-wxshop_maintenance-data,target=/state,readonly \
            --mount type=volume,source=platform-wxshop_maintenance-control,target=/control \
            --mount "type=bind,source=$ROOT_DIR/deploy,target=/deployment,readonly" \
            --volume "$RUNTIME_DIR:/runtime" --env CARATCRAFT_EMPTY_INSTALL \
            --env "CARATCRAFT_LOCAL_OPERATION=$LOCAL_OPERATION" --env "INSTALL_DIR=$ROOT_DIR/deploy" \
            carat-craft-maintenance:local python -B /deployment/tools/reinstall.py || {
                code=$?
                if [[ "$code" == 2 ]]; then INSTALL_CANCELLED=true; exit 0; fi
                case "$code" in
                    3) RESUME_INSTALL=true ;;
                    4) RESUME_INSTALL=configured ;;
                    *) exit "$code" ;;
                esac
            }
        ENV_FILE="$RUNTIME_DIR/.env"
        FRESH_ENVIRONMENT=true
        NO_BUILD=true
        if [[ "$RESUME_INSTALL" == false ]]; then initialize_environment; fi
        assert_startup_configuration
        start_local_environment
        start_developer_network
    elif [[ -n "$PACKAGE_OUTPUT" ]]; then
        [[ -f "$ROOT_DIR/.private/release-signing.pem" ]] || { echo '缺少本机发行签名私钥, 请从安全备份恢复。' >&2; exit 1; }
        if [[ -d "$PACKAGE_OUTPUT" ]]; then
            package_dir="$(cd "$PACKAGE_OUTPUT" && pwd)"
            package_target=/output
            package_display="$package_dir"
        else
            package_dir="$(cd "$(dirname "$PACKAGE_OUTPUT")" && pwd)"
            package_target="/output/$(basename "$PACKAGE_OUTPUT")"
            package_display="$package_dir/$(basename "$PACKAGE_OUTPUT")"
        fi
        docker run --rm --network none --mount type=bind,source=/var/run/docker.sock,target=/var/run/docker.sock \
            --mount "type=bind,source=$ROOT_DIR,target=/source,readonly" \
            --mount "type=bind,source=$package_dir,target=/output" carat-craft-maintenance:local \
            python /source/tools/delivery/package-release.py --output "$package_target" \
            --display-output "$package_display" --key /source/.private/release-signing.pem
        echo '发行包生成成功。当前运行环境仍在使用原版本，请通过管理后台上传发行包完成升级。'
    else
        echo '构建完成。'
    fi
    exit
fi
if [[ "$ACTION" == start || "$ACTION" == restart ]]; then prepare_local_start; fi
[[ -f "$ENV_FILE" ]] || { echo "缺少运行配置 $ENV_FILE, 请恢复原配置或运行标准启动入口。"; exit 1; }

case "$ACTION" in
    stop) compose down --remove-orphans ;;
    status) compose ps ;;
    logs) compose logs --follow --tail=200 ;;
    upgrade-db) assert_startup_configuration; upgrade_local_database ;;
    reset-db) assert_startup_configuration; reset_test_data_volumes ;;
    init-db) assert_startup_configuration; initialize_local_database ;;
    start|restart)
        assert_startup_configuration
        assert_host_disk
        set_start_revisions
        set_git_revision
        start_local_environment
        start_developer_network
        ;;
esac
