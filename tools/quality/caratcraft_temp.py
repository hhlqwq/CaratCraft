"""按宿主系统选择测试临时目录, 禁止相对路径落入源码树."""

from datetime import datetime
import os
from pathlib import Path


def fixture_directory(day=None):
    """返回按日期隔离的绝对路径, 目录由调用方按需创建."""
    override = os.environ.get("CARATCRAFT_TEST_TEMP")
    if override:
        base = Path(override)
        if not base.is_absolute():
            raise ValueError("CARATCRAFT_TEST_TEMP 必须是当前系统的绝对路径")
    elif os.name == "nt":
        drive = "D:/" if Path("D:/").is_dir() else "C:/"
        base = Path(drive) / "tmp/hailongcodex"
    else:
        base = Path("/tmp/hailongcodex")
    value = day or os.environ.get("CARATCRAFT_TEST_DATE") or datetime.now().date().isoformat()
    return base / datetime.strptime(value, "%Y-%m-%d").date().isoformat()
