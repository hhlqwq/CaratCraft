"""采集有明确来源的Docker宿主及六服务指标, 历史只保留实际采样."""

from collections import deque
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
import json
import os
from pathlib import Path
import platform
import re
import threading
import time

import docker_api

STATE = Path(os.environ.get("CARATCRAFT_MAINTENANCE_STATE", "/state"))
LOCK = threading.Lock()
SNAPSHOT = {"status": "COLLECTING", "message": "正在采集首个真实样本", "history": []}
PREVIOUS = {}
HISTORY = deque(maxlen=240)


def optional_number(path):
    """只读内核现成数值文件, 缺失或权限不足保持未知."""
    try:
        return int(path.read_text().strip())
    except (OSError, ValueError):
        return None


def hardware_snapshot(sys_root):
    """复用Linux已有hwmon及DRM只读接口, 不安装驱动或挂载设备节点."""
    temperatures = []
    for folder in (sys_root / 'class/hwmon').glob('hwmon*'):
        try:
            name = (folder / 'name').read_text().strip()
        except OSError:
            continue
        if name not in ('coretemp', 'k10temp', 'cpu_thermal', 'soc_thermal'):
            continue
        for path in folder.glob('temp*_input'):
            number = optional_number(path)
            if number is not None and -20000 < number < 150000:
                temperatures.append({'name': name + ' / ' + path.stem, 'celsius': number / 1000})
    graphics = []
    for folder in (sys_root / 'class/drm').glob('card[0-9]*'):
        if not folder.name.removeprefix('card').isdigit():
            continue
        device = folder / 'device'
        try:
            vendor = (device / 'vendor').read_text().strip()
            identifier = (device / 'device').read_text().strip()
        except OSError:
            continue
        values = {'name': {'0x1002': 'AMD', '0x10de': 'NVIDIA', '0x8086': 'Intel'}.get(vendor, '显示设备')
                          + ' / PCI ' + identifier, 'modelReason': '内核未公开完整商品型号',
                  'origin': 'Linux DRM/sysfs只读接口',
                  'memoryTotal': optional_number(device / 'mem_info_vram_total'),
                  'memoryUsed': optional_number(device / 'mem_info_vram_used'),
                  'utilizationPercent': optional_number(device / 'gpu_busy_percent'),
                  'temperature': None}
        for sensor in (device / 'hwmon').glob('hwmon*/temp1_input'):
            number = optional_number(sensor)
            if number is not None and -20000 < number < 150000:
                values['temperature'] = number / 1000
                break
        values['missingReason'] = '缺失指标未由当前驱动以可读sysfs文件公开'
        graphics.append(values)
    return temperatures, graphics


def recent_history(records, now):
    """只保留最近一小时已经发生的样本, 停机缺口保持缺失."""
    cutoff = now - timedelta(hours=1)
    result = []
    for record in records:
        try:
            sampled = datetime.fromisoformat(record['time'])
            if cutoff <= sampled <= now:
                result.append(record)
        except (ValueError, TypeError, KeyError):
            continue
    return result[-240:]


def unavailable(reason="当前环境无法读取"):
    """缺失指标显式携带原因, 不填充伪造的零值."""
    return {"supported": False, "reason": reason}


def ratio(used, total):
    """将真实计数转换为有界百分比, 缺少分母时保留未知."""
    return round(max(0, min(100, used * 100 / total)), 2) if total else None


def service_snapshot(service):
    """读取单服务的真实状态及累计计数, 首次CPU样本保持未知."""
    try:
        metadata = docker_api.inspect(service)
        state = metadata["State"]
        config = metadata["Config"]
        labels = config.get("Labels") or {}
        result = {"service": service, "name": docker_api.NAMES[service], "status": state["Status"],
                  "health": state.get("Health", {}).get("Status", "未配置"), "startedAt": state.get("StartedAt"),
                  "version": software_version(service, config),
                  "restartCount": metadata.get("RestartCount", 0), "imageId": metadata["Image"],
                  "image": config["Image"], "sourceDigest": labels.get("io.caratcraft.source-digest")}
        if state["Running"]:
            stats = docker_api.request("/containers/" + metadata["Id"] + "/stats?stream=false&one-shot=true")
            cpu = stats.get("cpu_stats", {})
            memory = stats.get("memory_stats", {})
            total = cpu.get("cpu_usage", {}).get("total_usage", 0)
            system = cpu.get("system_cpu_usage", 0)
            previous = PREVIOUS.get(service)
            percent = None
            if previous and system > previous[1] and total >= previous[0]:
                percent = round((total - previous[0]) * cpu.get("online_cpus", 1) * 100 / (system - previous[1]), 2)
            PREVIOUS[service] = (total, system)
            cache = memory.get("stats", {}).get("inactive_file", 0)
            used = max(0, memory.get("usage", 0) - cache)
            result.update(cpuPercent=percent, memoryUsed=used, memoryLimit=memory.get("limit"),
                          memoryPercent=ratio(used, memory.get("limit", 0)))
        return result
    except (OSError, ValueError, RuntimeError, KeyError) as error:
        return {"service": service, "name": docker_api.NAMES[service], "status": "UNAVAILABLE",
                "message": "容器指标不可读取", "reason": type(error).__name__}


def software_version(service, config):
    """只返回镜像实际版本标签和官方数据服务的版本元数据, 不将镜像标识冒充版本."""
    version = (config.get('Labels') or {}).get('org.opencontainers.image.version')
    allowed = {'mysql': 'MYSQL_VERSION=', 'redis': 'REDIS_VERSION='}.get(service)
    if not version and allowed:
        version = next((entry[len(allowed):] for entry in config.get('Env', []) or []
                        if entry.startswith(allowed)), None)
    return version if isinstance(version, str) and len(version) <= 80 and re.fullmatch(
        r'v?\d+\.\d+(?:\.\d+)?(?:[-+._][0-9A-Za-z.-]+)?', version) else None


def host_snapshot(info):
    """宿主内核数据注明Docker虚拟机或Linux宿主, Mac物理硬件保持不可用."""
    desktop = "desktop" in info.get("OperatingSystem", "").lower()
    result = {"origin": "DOCKER_VM" if desktop else "DOCKER_HOST_KERNEL",
              "originLabel": "Docker Desktop Linux虚拟机" if desktop else "Docker宿主Linux内核",
              "physicalHost": unavailable("容器无法读取Mac物理硬件" if desktop else "内核可能运行于虚拟机, 无法确认物理硬件"),
              "os": info.get("OperatingSystem"), "architecture": info.get("Architecture", platform.machine()),
              "cores": info.get("NCPU"), "temperature": unavailable(), "gpu": unavailable("未配置受支持的GPU驱动采集"),
              "memoryTotal": info.get("MemTotal"), "cpuPercent": None}
    try:
        proc = Path("/host/proc")
        memory = {}
        for line in (proc / "meminfo").read_text().splitlines():
            key, value = line.split(":", 1)
            memory[key] = int(value.strip().split()[0]) * 1024
        total, free = memory["MemTotal"], memory["MemAvailable"]
        result.update(memoryTotal=total, memoryAvailable=free, memoryUsed=total-free, memoryPercent=ratio(total-free, total))
        result["uptimeSeconds"] = float((proc / "uptime").read_text().split()[0])
        result["load"] = [float(value) for value in (proc / "loadavg").read_text().split()[:3]]
        cpu_values = [int(value) for value in (proc / "stat").read_text().splitlines()[0].split()[1:9]]
        ticks, idle = sum(cpu_values), sum(cpu_values[3:5])
        previous = PREVIOUS.get("host-cpu")
        if previous and ticks > previous[0]:
            result["cpuPercent"] = ratio(ticks-previous[0]-(idle-previous[1]), ticks-previous[0])
        PREVIOUS["host-cpu"] = (ticks, idle)
        model = next((line.split(":", 1)[1].strip() for line in (proc / "cpuinfo").read_text().splitlines()
                      if line.startswith(("model name", "Hardware"))), None)
        result["cpuModel"] = model or unavailable("宿主未公开CPU型号")
        now = time.monotonic()
        networks = []
        for line in (proc / "1/net/dev").read_text().splitlines()[2:]:
            interface, values = line.split(":", 1)
            values = values.split()
            receive, transmit = int(values[0]), int(values[8])
            previous = PREVIOUS.get("net-" + interface)
            elapsed = now - previous[2] if previous else 0
            networks.append({"name": interface.strip(), "receivedBytes": receive, "sentBytes": transmit,
                             "receiveBytesPerSecond": max(0, (receive-previous[0])/elapsed) if elapsed else None,
                             "sendBytesPerSecond": max(0, (transmit-previous[1])/elapsed) if elapsed else None})
            PREVIOUS["net-" + interface] = (receive, transmit, now)
        result["networks"] = networks
        temperatures = []
        for sensor in Path("/host/sys/class/thermal").glob("thermal_zone*/temp"):
            try:
                value = int(sensor.read_text().strip()) / 1000
                if -20 < value < 150:
                    temperatures.append(value)
            except (OSError, ValueError):
                continue
        if temperatures:
            result["temperature"] = {"supported": True, "readingsCelsius": temperatures}
    except (OSError, ValueError, KeyError):
        result["kernelDetails"] = unavailable("只读宿主内核挂载不可用")
    temperatures, graphics = hardware_snapshot(Path('/host/sys'))
    if temperatures:
        result['temperature'] = {'supported': True, 'readingsCelsius': [item['celsius'] for item in temperatures],
                                 'sensors': temperatures, 'origin': 'Linux已有CPU hwmon只读接口'}
    if graphics:
        result['gpu'] = {'supported': True, 'devices': graphics, 'origin': 'Linux已有DRM只读接口'}
    disk = os.statvfs(STATE)
    result["storage"] = {"origin": "维护持久卷所在文件系统", "total": disk.f_blocks * disk.f_frsize,
                         "available": disk.f_bavail * disk.f_frsize,
                         "percent": ratio(disk.f_blocks-disk.f_bfree, disk.f_blocks),
                         "io": unavailable("当前挂载无法唯一映射到物理块设备")}
    return result


def collect_loop():
    """每15秒采样并保留最近一小时真实趋势, 服务退出前不阻塞业务请求."""
    global SNAPSHOT
    STATE.mkdir(parents=True, exist_ok=True)
    path = STATE / "metrics-history.json"
    try:
        records = json.loads(path.read_text())
        HISTORY.extend(recent_history(records, datetime.now(timezone.utc)))
    except (OSError, ValueError, TypeError):
        pass
    while True:
        start = time.monotonic()
        try:
            info = docker_api.request("/info")
            host = host_snapshot(info)
            with ThreadPoolExecutor(max_workers=6) as executor:
                services = list(executor.map(service_snapshot, docker_api.NAMES))
            sampled = datetime.now(timezone.utc).isoformat()
            HISTORY.append({"time": sampled, "cpuPercent": host.get("cpuPercent"), "memoryPercent": host.get("memoryPercent"),
                            "services": [{key: item.get(key) for key in ("service", "name", "cpuPercent", "memoryUsed", "memoryPercent", "status")} for item in services]})
            recent = recent_history(HISTORY, datetime.now(timezone.utc))
            HISTORY.clear()
            HISTORY.extend(recent)
            snapshot = {"status": "OK", "sampledAt": sampled, "intervalSeconds": 15, "host": host,
                        "services": services, "history": list(HISTORY)}
            temporary = path.with_suffix(".tmp")
            temporary.write_text(json.dumps(list(HISTORY)))
            temporary.replace(path)
            with LOCK:
                SNAPSHOT = snapshot
        except (OSError, ValueError, RuntimeError) as error:
            print(f'CC_MAINT WARN MONITOR_COLLECTION {type(error).__name__}', flush=True)
            with LOCK:
                SNAPSHOT = {"status": "UNAVAILABLE", "message": str(error), "history": list(HISTORY)}
        time.sleep(max(1, 15 - (time.monotonic()-start)))


def current():
    """返回已经采集的真实快照, 不由网页请求触发高频采集."""
    with LOCK:
        return SNAPSHOT
