#!/usr/bin/env bash

# 用户入口只执行安装, 不透传开发参数.
set -eu
[[ $# -eq 0 ]] || exit 1
exec bash "$(dirname "$0")/../tools/dev.sh" install
