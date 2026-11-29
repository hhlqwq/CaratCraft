#!/usr/bin/env bash

# 复用标准Build及签名流程, 发行元数据和架构由Docker内工具读取.
set -euo pipefail

SECONDS=0
trap 'printf "发行总耗时 %s 秒\n" "$SECONDS"' EXIT
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"

if [[ $# -ne 0 ]]; then
    echo 'Release无需参数, 请在release.json维护版本及发行说明。' >&2
    exit 1
fi
echo '[发行] 检查既有签名私钥及输出目录...'
if [[ ! -f "$ROOT_DIR/.private/release-signing.pem" ]]; then
    echo '缺少.private/release-signing.pem, 请恢复既有发行私钥。' >&2
    exit 1
fi
mkdir -p "$ROOT_DIR/releases"
echo '[发行] 执行标准增量构建及签名打包...'
bash "$SCRIPT_DIR/build-local-test.sh" --package "$ROOT_DIR/releases"
