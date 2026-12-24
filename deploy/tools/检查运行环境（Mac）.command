#!/usr/bin/env bash

# 只检查配置与服务状态.
exec bash "$(dirname "$0")/dev.sh" diagnose
