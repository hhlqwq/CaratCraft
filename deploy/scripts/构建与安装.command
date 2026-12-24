#!/usr/bin/env bash

# 双击显示菜单, 非交互调用仍按常规构建执行.
set -eu
cd "$(dirname "$0")"
if [[ $# -gt 0 || ! -t 0 ]]; then exec bash dev.sh build "$@"; fi
exec bash dev.sh menu
