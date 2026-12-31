#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""LanCmd Agent - 局域网命令接收端（Windows 后台静默运行，兼容 Linux/macOS 调试）。

Python 部分只依赖标准库；画面采集使用同目录 LanCmdCapture.exe。
首次连接或替换凭据需在电脑确认，之后重连需要通过一次性挑战验证凭据。

常用:
    pythonw lan_command_agent.py                 # 静默启动（无控制台）
    python  lan_command_agent.py --console       # 前台启动，输出日志
    python  lan_command_agent.py --install-autostart
    python  lan_command_agent.py --uninstall-autostart
    python  lan_command_agent.py --status
    python  lan_command_agent.py --stop
    python  lan_command_agent.py --reset-pairing
"""

import base64
import ctypes
import errno
import hashlib
import hmac
import io
import json
import logging
import logging.handlers
import os
import platform
import re
import secrets
import shutil
import stat
from pathlib import Path
import signal
import socket
import subprocess
import sys
import threading
import time
import uuid

# The portable Python runtime excludes the script directory from sys.path.
# Initialize it before *any* sibling import, including storage_reads below.
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

APP_ID = "LANCMD"
VERSION = "4.6.2"
BUILD_VERSION = "3.18.23"
RELEASE_TAG = "v4.6.2"
DEF_TCP_PORT = 47823
DEF_UDP_PORT = 47824
MAX_LINE = 64 * 1024 * 1024  # 单帧上限 64MB（含 base64 文件）

IS_WIN = os.name == "nt"


def _frozen_name():
    if not getattr(sys, "frozen", False):
        return ""
    return os.path.splitext(os.path.basename(sys.executable))[0].lower()


# LanCmdCtl.exe 是同一个脚本打出来的控制台版，只做管理，绝不自己起服务
IS_CTL_EXE = (_frozen_name() == "lancmdctl" or
              os.environ.get("LANCMD_LAUNCHER") == "LanCmdCtl")

# ---------------------------------------------------------------- 配置与状态


def _app_dir():
    if IS_WIN:
        base = os.environ.get("APPDATA") or os.path.expanduser("~")
        return os.path.join(base, "LanCmd")
    base = os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config")
    return os.path.join(base, "lancmd")


APP_DIR = _app_dir()
CFG_PATH = os.path.join(APP_DIR, "agent.json")
UUID_PATH = os.path.join(APP_DIR, "uuid")
PAIR_PATH = os.path.join(APP_DIR, "paired.json")
PID_PATH = os.path.join(APP_DIR, "agent.pid")
LOG_PATH = os.path.join(APP_DIR, "agent.log")

DEFAULT_CFG = {
    "name": "",
    "bind": "0.0.0.0",
    "port": DEF_TCP_PORT,
    "discovery_port": DEF_UDP_PORT,
    # 0 = 不限制命令执行时长
    "exec_timeout": 0,
    "max_file_bytes": 32 * 1024 * 1024,
    "max_upload_bytes": 4 * 1024 * 1024 * 1024,
    "chunk_bytes": 512 * 1024,
    "transfer_idle_sec": 600,
    "log": True,
}

_cfg_lock = threading.Lock()
_pair_lock = threading.Lock()
log = logging.getLogger("lancmd")


def ensure_dirs():
    os.makedirs(APP_DIR, exist_ok=True)


def load_json(path, default):
    try:
        with io.open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        return data if isinstance(data, dict) else default
    except Exception:
        return default


def save_json(path, data):
    ensure_dirs()
    tmp = path + ".tmp"
    with io.open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    os.replace(tmp, path)


def load_cfg():
    cfg = dict(DEFAULT_CFG)
    disk = load_json(CFG_PATH, {})
    cfg.update(disk)
    if not cfg.get("name"):
        cfg["name"] = socket.gethostname() or "PC"

    return cfg


def save_cfg(cfg):
    save_json(CFG_PATH, cfg)


def setup_logging(console=False):
    ensure_dirs()
    log.setLevel(logging.INFO)
    log.handlers[:] = []
    fmt = logging.Formatter("%(asctime)s %(levelname)s %(message)s", "%Y-%m-%d %H:%M:%S")
    if cfg_or_default().get("log", True):
        fh = logging.handlers.RotatingFileHandler(
            LOG_PATH, maxBytes=1024 * 1024, backupCount=2, encoding="utf-8"
        )
        fh.setFormatter(fmt)
        log.addHandler(fh)
    if console:
        sh = logging.StreamHandler(sys.stdout)
        sh.setFormatter(fmt)
        log.addHandler(sh)
    if not log.handlers:
        log.addHandler(logging.NullHandler())


_cfg_cache = {}


def cfg_or_default():
    if not _cfg_cache:
        _cfg_cache.update(load_cfg())
    return _cfg_cache


# ---------------------------------------------------------------- 工具函数


def decode_bytes(raw):
    """Windows 中文系统下 cmd 输出可能是 GBK/936，逐级回退。"""
    for enc in ("utf-8", "gbk", "mbcs", "latin-1"):
        try:
            return raw.decode(enc)
        except (UnicodeDecodeError, LookupError):
            continue
    return raw.decode("utf-8", "replace")


def machine_id():
    """Legacy machine code (hostname + arch + cores + install dir). Kept for
    old phones and as an auxiliary check; it can collide on identically named
    machines, so new phones prefer machine_uuid()."""
    raw = "|".join(
        [platform.node(), platform.machine(), str(os.cpu_count() or 0), APP_DIR]
    )
    return hashlib.sha1(raw.encode("utf-8", "replace")).hexdigest()[:10]


_machine_uuid = ""
_uuid_lock = threading.Lock()


def machine_uuid():
    """Random per-machine id, persisted in the user profile (not the program
    folder), so two computers with the same name/config get different ids."""
    global _machine_uuid
    with _uuid_lock:
        if _machine_uuid:
            return _machine_uuid
        try:
            with io.open(UUID_PATH, "r", encoding="utf-8-sig") as f:
                value = f.read().strip().lower()
        except (OSError, UnicodeError):
            value = ""
        if not re.fullmatch(r"[0-9a-f]{32}", value):
            value = uuid.uuid4().hex
            try:
                ensure_dirs()
                tmp = UUID_PATH + ".tmp"
                with io.open(tmp, "w", encoding="utf-8") as f:
                    f.write(value)
                os.replace(tmp, UUID_PATH)
            except OSError:
                pass
        _machine_uuid = value
        return value


# ---------------------------------------------------------------- 防火墙
#
# 这是「Windows 开热点、手机连不上」的头号原因：
# 热点网络被系统判为「公用网络」，入站 47823/47824 默认被拦，
# 而局域网广播又能收到，表现出来就是「能发现但连不上」甚至完全没反应。

FW_RULES = (("LanCmd-TCP", "TCP", "47823"), ("LanCmd-UDP", "UDP", "47824"))


def is_admin():
    if not IS_WIN:
        return False
    try:
        return bool(ctypes.windll.shell32.IsUserAnAdmin())
    except Exception:
        return False


def _netsh(args, timeout=15):
    try:
        r = subprocess.run(
            ["netsh"] + args,
            stdin=DEVNULL_IN,
            capture_output=True,
            timeout=timeout,
            creationflags=_no_window_flags(),
        )
        return r.returncode, decode_bytes(r.stdout + r.stderr)
    except Exception as e:
        return 1, str(e)


def _block_inbound_always():
    """Windows 有个隐藏坑：即便加了放行规则，
    若当前配置文件是 BlockInboundAlways，入站仍然全被拒。
    热点/公用网络下这个设置很常见，必须单独查。"""
    rc, out = _netsh(["advfirewall", "show", "allprofiles"])
    if rc != 0:
        return False
    low = out.lower()
    return "blockinboundalways" in low.replace(" ", "")


def firewall_status():
    """返回 {'ok', 'rules', 'block_inbound', 'supported'}。只读，不需要管理员。"""
    if not IS_WIN:
        return {"ok": True, "rules": {}, "block_inbound": False, "supported": False}
    rules = {}
    for name, proto, port in FW_RULES:
        rc, out = _netsh(["advfirewall", "firewall", "show", "rule", "name=%s" % name])
        rules[name] = rc == 0 and "4782" in out
    blocked = _block_inbound_always()
    # 规则齐了但策略是“阻止所有入站”，实际照样连不上
    ok = all(rules.values()) and not blocked
    return {
        "ok": ok,
        "rules": rules,
        "block_inbound": blocked,
        "supported": True,
    }


def firewall_fix(remove=False):
    """添加/删除入站放行规则。需要管理员权限。"""
    if not IS_WIN:
        return {"ok": False, "error": "仅支持 Windows"}
    if not is_admin():
        return {"ok": False, "error": "需要管理员权限", "need_admin": True}

    results = []
    for name, proto, port in FW_RULES:
        _netsh(["advfirewall", "firewall", "delete", "rule", "name=%s" % name])
        if remove:
            results.append("%s 已移除" % name)
            continue
        rc, out = _netsh([
            "advfirewall", "firewall", "add", "rule",
            "name=%s" % name,
            "dir=in",
            "action=allow",
            "protocol=%s" % proto,
            "localport=%s" % port,
            "profile=any",
            "enable=yes",
        ])
        results.append("%s %s" % (name, "OK" if rc == 0 else "失败: %s" % out.strip()))
        log.info("防火墙规则 %s: %s", name, "OK" if rc == 0 else out.strip())

    status = firewall_status()
    return {"ok": status["ok"], "detail": results, "status": status}


def _elevate_self(args):
    """以管理员身份重新运行自己处理防火墙。"""
    try:
        if getattr(sys, "frozen", False):
            exe, params = sys.executable, " ".join(args)
        else:
            exe = sys.executable
            params = '"%s" %s' % (os.path.abspath(__file__), " ".join(args))
        rc = ctypes.windll.shell32.ShellExecuteW(None, "runas", exe, params, None, 1)
        return rc > 32
    except Exception as e:
        log.warning("提权失败: %s", e)
        return False


# 真 VPN：这类网卡有地址但到不了局域网，广播走它们必然失败，要排除
VPN_HINTS = ("tap", "tun", "vpn", "ppp", "wireguard", "utun", "ipsec",
             "zerotier", "tailscale", "clash", "sing-box", "singbox", "openvpn",
             "wireguard", "softether", "hamachi", "radmin")

# 开热点后 Windows 会多出这类网卡，它就是手机看到的“网关”，必须保留
HOTSPOT_HINTS = ("wi-fi direct", "wifi direct", "本地连接*", "local area connection*",
                 "mobile hotspot", "移动热点")


def _is_vpn_name(name):
    low = (name or "").lower()
    return any(h in low for h in VPN_HINTS)


def _is_hotspot_name(name):
    low = (name or "").lower()
    return any(h in low for h in HOTSPOT_HINTS)


def list_ipv4_interfaces():
    """返回 [{ip, adapter, virtual}]。

    VPN/虚拟网卡单独标记：它们通常有地址但到不了局域网，
    广播若走它们就会“发现了却连不上”。
    """
    items = []
    if IS_WIN:
        try:
            r = subprocess.run(
                ["ipconfig"],
                stdin=DEVNULL_IN,
                capture_output=True,
                timeout=8,
                creationflags=_no_window_flags(),
            )
            text = decode_bytes(r.stdout)
        except Exception:
            text = ""
        adapter = ""
        for raw in text.splitlines():
            line = raw.strip()
            if not line:
                continue
            low = line.lower()
            if low.startswith("adapter") or "适配器" in line:
                adapter = line.rstrip(":").split(":")[-1].strip()
            m = re.search(r"ipv4[^:]*:\s*([0-9]{1,3}(?:\.[0-9]{1,3}){3})", low)
            if m:
                ip = m.group(1)
                if ip.startswith("127.") or ip.startswith("169.254."):
                    continue
                items.append({
                    "ip": ip,
                    "adapter": adapter or "unknown",
                    "vpn": _is_vpn_name(adapter),
                    "hotspot": _is_hotspot_name(adapter),
                })
    else:
        try:
            r = subprocess.run(
                ["ip", "-4", "-o", "addr", "show"],
                stdin=DEVNULL_IN, capture_output=True, timeout=8
            )
            for line in decode_bytes(r.stdout).splitlines():
                m = re.search(r"\d+:\s+(\S+).*?inet\s+([0-9.]+)/", line)
                if not m:
                    continue
                name, ip = m.group(1), m.group(2)
                if ip.startswith("127.") or ip.startswith("169.254."):
                    continue
                items.append({
                    "ip": ip,
                    "adapter": name,
                    "vpn": _is_vpn_name(name),
                    "hotspot": _is_hotspot_name(name),
                })
        except Exception:
            pass

    if not items:
        # 兜底：靠默认路由探测出口地址
        try:
            probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            try:
                probe.connect(("8.8.8.8", 53))
                ip = probe.getsockname()[0]
            finally:
                probe.close()
            if ip and not ip.startswith("127."):
                items.append({"ip": ip, "adapter": "default", "vpn": False, "hotspot": False})
        except Exception:
            pass

    # 去重（同一 IP 可能被多个适配器报告）
    seen, out = set(), []
    for it in items:
        if it["ip"] in seen:
            continue
        seen.add(it["ip"])
        out.append(it)
    return out


def lan_ips(include_virtual=False):
    return [i["ip"] for i in list_ipv4_interfaces() if include_virtual or not i["vpn"]]


def hotspot_ips():
    """Windows 开热点时手机侧的“网关”地址，通常是 192.168.137.1。"""
    return [i["ip"] for i in list_ipv4_interfaces() if i.get("hotspot")]


def human_size(n):
    units = ["B", "KB", "MB", "GB", "TB"]
    f = float(n)
    for u in units:
        if f < 1024 or u == units[-1]:
            return ("%d%s" % (f, u)) if u == "B" else ("%.1f%s" % (f, u))
        f /= 1024.0
    return str(n)


class ProtocolError(Exception):
    pass


class RpcError(Exception):
    def __init__(self, message, code=1):
        Exception.__init__(self, message)
        self.message = message
        self.code = code


# ---------------------------------------------------------------- 命令实现


def _no_window_flags():
    if IS_WIN:
        return 0x08000000  # CREATE_NO_WINDOW，避免闪黑框
    return 0


# pythonw.exe 没有标准输入输出。子进程若继承到无效句柄，
# 在 Windows 上可能直接报 [WinError 6] 句柄无效，导致 netsh 之类的调用失败。
DEVNULL_IN = subprocess.DEVNULL


def _shell_argv(shell, line):
    shell = (shell or "cmd").lower()
    if shell == "powershell":
        ps = shutil.which("powershell") or "powershell"
        return [
            ps,
            "-NoProfile",
            "-NonInteractive",
            "-ExecutionPolicy",
            "Bypass",
            "-Command",
            "[Console]::OutputEncoding=[Text.Encoding]::UTF8; " + line,
        ]
    if not IS_WIN:
        return ["/bin/sh", "-c", line]
    if shell in ("sh", "bash"):
        raise RpcError("Windows 接收端请使用 cmd 或 powershell 模式")
    return ["cmd", "/c", "chcp 65001>nul & " + line]


def run_exec(line, shell="cmd", cwd=None, timeout=None):
    if not line:
        raise RpcError("命令为空")
    cfg = cfg_or_default()
    # 0 表示不限制：客户端没传 timeout、配置也没设上限时，一直等命令自己结束
    timeout = float(timeout if timeout is not None else cfg["exec_timeout"])
    if timeout <= 0:
        timeout = None
    argv = _shell_argv(shell, line)
    started = time.time()

    out_chunks, err_chunks = [], []

    def reader(stream, sink):
        # 必须用 read1：BufferedReader.read(n) 会一直攒够 n 字节或等到 EOF，
        # 遇到 hold 住管道的分离进程就一个字节也读不出来。
        read = getattr(stream, "read1", None) or stream.read
        try:
            while True:
                chunk = read(65536)
                if not chunk:
                    break
                sink.append(chunk)
        except Exception:
            pass
        finally:
            try:
                stream.close()
            except Exception:
                pass

    try:
        proc = subprocess.Popen(
            argv,
            cwd=cwd or (os.path.join(os.environ.get("SystemRoot",r"C:\Windows"),"System32") if IS_WIN and shell=="cmd" else None),
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            stdin=subprocess.DEVNULL,
            creationflags=_no_window_flags(),
        )
    except FileNotFoundError:
        raise RpcError("找不到解释器: %s" % argv[0])

    # 用独立线程读，进程退出后最多再等一小会儿就把管道关掉。
    #
    # 关键：不能用 subprocess.run / communicate()。
    # 它们会一直读到管道 EOF；而像 `start notepad`、`start cmd` 这类命令
    # 会派生一个脱离的进程并让它继承管道，EOF 永远不到，
    # 于是 handler 把整条连接卡满 300 秒，手机端心跳全超时后就判定掉线——
    # 用户看到的就是「执行命令直接报发送失败」。
    t_out = threading.Thread(target=reader, args=(proc.stdout, out_chunks), daemon=True)
    t_err = threading.Thread(target=reader, args=(proc.stderr, err_chunks), daemon=True)
    t_out.start()
    t_err.start()

    timed_out = False
    try:
        code = proc.wait(timeout=timeout)   # timeout=None → 无限等待
    except subprocess.TimeoutExpired:
        timed_out = True
        code = 124
        try:
            proc.kill()
        except Exception:
            pass
        try:
            proc.wait(timeout=5)
        except Exception:
            pass

    # 给读取线程一点收尾时间，但绝不等 EOF
    t_out.join(0.6)
    t_err.join(0.6)
    # 线程还没结束，说明有子进程仍持有管道（start / & 这类），输出可能不完整
    still_open = t_out.is_alive() or t_err.is_alive()

    out = decode_bytes(b"".join(out_chunks))
    err = decode_bytes(b"".join(err_chunks))
    if timed_out:
        err += "\n[超时 %.0fs，进程已终止]" % timeout

    return {
        "code": code,
        "out": out,
        "err": err,
        "ms": int((time.time() - started) * 1000),
        "detached": still_open,
    }


def cmd_info():
    cfg = cfg_or_default()
    if IS_WIN:
        try:
            uptime = int(ctypes.windll.kernel32.GetTickCount64() / 1000)
        except Exception:
            uptime = None
    else:
        try:
            with io.open("/proc/uptime", "r") as f:
                uptime = int(float(f.read().split()[0]))
        except Exception:
            uptime = None
    return {
        "name": cfg["name"],
        "host": socket.gethostname(),
        "user": os.environ.get("USERNAME") or os.environ.get("USER") or "",
        "os": "%s %s" % (platform.system(), platform.release()),
        "arch": platform.machine(),
        "python": platform.python_version(),
        "agent": VERSION,
        "cpus": os.cpu_count(),
        "cwd": os.getcwd(),
        "uptime_s": int(uptime) if uptime else None,
        "drives": _drives(),
        "lan_ips": lan_ips(),
        "hotspot_ips": hotspot_ips(),
        "interfaces": list_ipv4_interfaces(),
        "firewall_ok": firewall_status()["ok"],
        "firewall_block_inbound": firewall_status()["block_inbound"],
        "admin": is_admin(),
        "features": remote_capabilities()["features"],
    }


from storage_reads import BoundedReads, DriveUsage
_drive_usage = DriveUsage(shutil.disk_usage)
_directory_reads = BoundedReads()


def _drives():
    if IS_WIN:
        # GetLogicalDrives only reads the drive-letter mask. exists(root) and
        # disk_usage on every letter used to block the whole serial RPC pipe.
        mask=ctypes.windll.kernel32.GetLogicalDrives()
        roots=[chr(65+index)+":\\" for index in range(26) if mask & (1<<index)]
        return _drive_usage.snapshot(roots)
    try:
        u = shutil.disk_usage("/")
        return [{"path": "/", "total": u.total, "free": u.free}]
    except Exception:
        return []


def cmd_storage():
    drives = _drives()
    for drive in drives:
        drive["used"] = max(0, drive["total"] - drive["free"])
        drive["percent"] = round(drive["used"] * 100 / drive["total"], 1) if drive["total"] else 0
    return {"drives": drives, "home": os.path.expanduser("~")}


def cmd_ls(path):
    target=os.path.abspath(os.path.expanduser(path or (os.environ.get("USERPROFILE") if IS_WIN else os.path.expanduser("~"))))
    try:
        return _directory_reads.read(os.path.normcase(target),lambda:_read_directory(target))
    except TimeoutError as exc:
        raise RpcError(str(exc))


def _read_directory(path):
    target = path or (os.environ.get("USERPROFILE") if IS_WIN else os.path.expanduser("~"))
    target = os.path.expanduser(target)
    if not os.path.isdir(target):
        raise RpcError("目录不存在: %s" % target)
    items = []
    try:
        names = os.listdir(target)
    except PermissionError:
        raise RpcError("没有权限读取: %s" % target)
    for name in sorted(names, key=lambda s: s.lower()):
        full = os.path.join(target, name)
        try:
            st = os.stat(full)
            entry_info = os.lstat(full)
            is_dir = os.path.isdir(full)
            items.append(
                {
                    "name": name,
                    "dir": is_dir,
                    "size": 0 if is_dir else st.st_size,
                    "mtime": int(st.st_mtime),
                    "readonly": bool(getattr(st, "st_file_attributes", 0) & 1),
                    "hidden": bool(getattr(st, "st_file_attributes", 0) & 2),
                    "system": bool(getattr(st, "st_file_attributes", 0) & 4),
                    "file_id": file_token(entry_info),
                    "link": stat.S_ISLNK(entry_info.st_mode) or bool(getattr(entry_info,"st_file_attributes",0)&0x400),
                }
            )
        except OSError:
            items.append({"name": name, "dir": False, "size": 0, "mtime": 0})
    return {"path": os.path.abspath(target), "items": items, "parent": os.path.dirname(os.path.abspath(target)),
            "file_id": file_token(os.lstat(target))}


def cmd_get(path, max_bytes=None):
    """小文件一次性返回；大文件请用 download begin/chunk。"""
    cfg = cfg_or_default()
    limit = int(max_bytes or cfg["max_file_bytes"])
    path = os.path.expanduser(path or "")
    if not path or not os.path.isfile(path):
        raise RpcError("文件不存在: %s" % path)
    size = os.path.getsize(path)
    if size > limit:
        raise RpcError(
            "文件 %s 超过单帧上限 %s，请用分块下载" % (human_size(size), human_size(limit)), 2
        )
    with open(path, "rb") as f:
        raw = f.read()
    return {
        "name": os.path.basename(path),
        "path": os.path.abspath(path),
        "size": size,
        "sha256": hashlib.sha256(raw).hexdigest(),
        "data": base64.b64encode(raw).decode("ascii"),
    }


def cmd_put(path, data, overwrite=True):
    """小文件一次性写入；大文件请用 upload begin/chunk/end。"""
    cfg = cfg_or_default()
    if not path:
        raise RpcError("目标路径为空")
    path = os.path.expanduser(path)
    try:
        raw = base64.b64decode(data or "", validate=True)
    except Exception:
        raise RpcError("payload 不是合法 base64")
    if len(raw) > cfg["max_file_bytes"]:
        raise RpcError("写入内容超过单帧上限 %s" % human_size(cfg["max_file_bytes"]), 2)
    if os.path.isdir(path):
        raise RpcError("目标是目录: %s" % path)
    if os.path.exists(path) and not overwrite:
        raise RpcError("目标已存在: %s" % path)
    parent = os.path.dirname(os.path.abspath(path))
    if parent and not os.path.isdir(parent):
        os.makedirs(parent, exist_ok=True)
    try:
        # The existence check above can become stale while another upload writes
        # the same path. Exclusive creation enforces overwrite=False atomically.
        with open(path, "wb" if overwrite else "xb") as f:
            f.write(raw)
    except FileExistsError:
        raise RpcError("目标已存在: %s" % path)
    except IsADirectoryError:
        raise RpcError("目标是目录: %s" % path)
    except PermissionError:
        raise RpcError("没有写入权限: %s" % path)
    except OSError as e:
        raise RpcError("写入失败: %s" % e)
    return {"path": os.path.abspath(path), "size": len(raw)}


# --- 分块上传：手机 -> 电脑 -------------------------------------------------


def _new_sid():
    return secrets.token_hex(8)


def _prune_transfers(st):
    """清掉长时间无进展的会话，避免手机中途消失后占着临时文件。"""
    idle = int(cfg_or_default().get("transfer_idle_sec", 600))
    now = time.time()
    for table in (st.uploads, st.downloads):
        for sid, sess in list(table.items()):
            if now - sess.get("ts", now) <= idle:
                continue
            try:
                sess["fh"].close()
            except Exception:
                pass
            part = sess.get("part")
            if part:
                try:
                    os.remove(part)
                except OSError:
                    pass
            table.pop(sid, None)
            log.info("传输会话超时清理 %s", sid)


def cmd_upload(q, st):
    cfg = cfg_or_default()
    action = str(q.get("action") or "begin")
    _prune_transfers(st)

    if action == "begin":
        path = os.path.expanduser(str(q.get("path") or ""))
        if not path:
            raise RpcError("目标路径为空")
        size = int(q.get("size") or 0)
        if size < 0:
            raise RpcError("文件大小非法")
        limit = int(cfg["max_upload_bytes"])
        if size > limit:
            raise RpcError("文件 %s 超过上限 %s" % (human_size(size), human_size(limit)), 2)
        overwrite = bool(q.get("overwrite", True))
        expected = q.get("file_id")
        if expected is not None:
            from file_jobs import snapshot
            if not os.path.exists(path) or file_token(snapshot(Path(path))) != expected:
                raise RpcError("电脑原件已变化，未覆盖；请保留手机副本并重新读取")
        if os.path.exists(path) and not overwrite:
            raise RpcError("目标已存在: %s" % path)
        if os.path.isdir(path):
            raise RpcError("目标是目录: %s" % path)
        parent = os.path.dirname(os.path.abspath(path))
        if parent and not os.path.isdir(parent):
            os.makedirs(parent, exist_ok=True)

        sid = _new_sid()
        part = path + "." + sid + ".lancmd-part"
        fh = open(part, "xb")
        st.uploads[sid] = {
            "fh": fh,
            "path": path,
            "part": part,
            "size": size,
            "overwrite": overwrite,
            "file_id": expected,
            "received": 0,
            "seq": 0,
            "sha": hashlib.sha256(),
            "ts": time.time(),
            "done": False,
        }
        log.info("上传开始 %s (%s) sid=%s", path, human_size(size), sid)
        return {"sid": sid, "chunk": int(cfg["chunk_bytes"]), "path": os.path.abspath(path)}

    sid = str(q.get("sid") or "")
    sess = st.uploads.get(sid)
    if sess is None:
        raise RpcError("上传会话不存在或已过期", 3)

    if action == "chunk":
        seq = int(q.get("seq") or 0)
        if seq != sess["seq"]:
            raise RpcError("分块序号错乱，期望 %d 收到 %d" % (sess["seq"], seq), 4)
        try:
            raw = base64.b64decode(q.get("data") or "", validate=True)
        except Exception:
            raise RpcError("分块不是合法 base64")
        if not raw and sess["size"] > 0:
            raise RpcError("分块内容为空")
        if len(raw) > sess["size"] - sess["received"]:
            raise RpcError("收到数据超过声明大小", 5)
        sess["fh"].write(raw)
        sess["sha"].update(raw)
        sess["received"] += len(raw)
        sess["seq"] += 1
        sess["ts"] = time.time()
        return {"received": sess["received"], "total": sess["size"]}

    if action == "end":
        try:
            sess["fh"].close()
            if sess["received"] != sess["size"]:
                raise RpcError(
                    "大小不匹配：收到 %d / 声明 %d" % (sess["received"], sess["size"]), 6
                )
            expect = str(q.get("sha256") or "")
            actual = sess["sha"].hexdigest()
            if expect and not hmac.compare_digest(expect.lower(), actual):
                raise RpcError("sha256 校验失败", 7)
            if sess.get("file_id") is not None:
                from file_jobs import snapshot
                if not os.path.exists(sess["path"]) or file_token(snapshot(Path(sess["path"]))) != sess["file_id"]:
                    raise RpcError("电脑原件在回传期间被修改，未覆盖；手机副本保留")
            if sess["overwrite"]:
                os.replace(sess["part"], sess["path"])
            else:
                try:
                    if IS_WIN:
                        # Windows rename refuses to replace an existing target.
                        os.rename(sess["part"], sess["path"])
                    else:
                        # POSIX rename replaces targets, so publish with an
                        # atomic no-replace hard link on this same filesystem.
                        os.link(sess["part"], sess["path"])
                except FileExistsError:
                    raise RpcError("目标已存在: %s" % sess["path"])
            sess["done"] = True
        finally:
            st.uploads.pop(sid, None)
            # Includes close/flush errors and failed commits. Never retain an
            # unusable session with a closed handle or a partial temporary file.
            try:
                sess["fh"].close()
            finally:
                try:
                    os.remove(sess["part"])
                except OSError:
                    pass
        log.info("上传完成 %s (%s)", sess["path"], human_size(sess["received"]))
        return {
            "path": os.path.abspath(sess["path"]),
            "size": sess["received"],
            "sha256": actual,
            "file_id": file_token(os.stat(sess["path"])),
        }

    if action == "abort":
        try:
            sess["fh"].close()
        except Exception:
            pass
        try:
            os.remove(sess["part"])
        except OSError:
            pass
        st.uploads.pop(sid, None)
        log.info("上传已取消 sid=%s", sid)
        return {"aborted": True}

    raise RpcError("未知上传动作: %s" % action)


# --- 分块下载：电脑 -> 手机 -------------------------------------------------


def cmd_download(q, st):
    cfg = cfg_or_default()
    action = str(q.get("action") or "begin")
    _prune_transfers(st)

    if action == "begin":
        path = os.path.expanduser(str(q.get("path") or ""))
        if not path or not os.path.isfile(path):
            raise RpcError("文件不存在: %s" % path)
        fh = open(path, "rb")
        try:
            info = os.fstat(fh.fileno())
            size = info.st_size
            expected = q.get("file_id")
            if expected is not None and (expected != file_token(info) or os.path.islink(path) or getattr(os.lstat(path),"st_file_attributes",0)&0x400):
                raise RpcError("所选文件已变化或属于链接，请刷新后重新下载")
            limit = int(cfg["max_upload_bytes"])
            if size > limit:
                raise RpcError("文件 %s 超过上限 %s" % (human_size(size), human_size(limit)), 2)
        except Exception:
            fh.close()
            raise
        sid = _new_sid()
        st.downloads[sid] = {
            "fh": fh,
            "path": path,
            "size": size,
            "file_id": expected,
            "ts": time.time(),
        }
        log.info("下载开始 %s (%s) sid=%s", path, human_size(size), sid)
        return {
            "sid": sid,
            "name": os.path.basename(path),
            "path": os.path.abspath(path),
            "size": size,
            "chunk": int(cfg["chunk_bytes"]),
        }

    sid = str(q.get("sid") or "")
    sess = st.downloads.get(sid)
    if sess is None:
        raise RpcError("下载会话不存在或已过期", 3)

    if action == "chunk":
        if sess.get("file_id") is not None and file_token(os.fstat(sess["fh"].fileno())) != sess["file_id"]:
            sess["fh"].close();st.downloads.pop(sid,None)
            raise RpcError("文件在下载期间已变化，已停止，未报告成功")
        offset = int(q.get("offset") or 0)
        want = int(q.get("len") or cfg["chunk_bytes"])
        if offset < 0 or offset > sess["size"]:
            raise RpcError("偏移越界")
        want = max(1, min(want, int(cfg["chunk_bytes"]) * 4))
        sess["fh"].seek(offset)
        raw = sess["fh"].read(want)
        sess["ts"] = time.time()
        return {
            "offset": offset,
            "data": base64.b64encode(raw).decode("ascii"),
            "eof": offset + len(raw) >= sess["size"],
            "size": sess["size"],
        }

    if action in ("end", "abort"):
        try:
            sess["fh"].close()
        except Exception:
            pass
        st.downloads.pop(sid, None)
        return {"closed": True}

    raise RpcError("未知下载动作: %s" % action)


def cmd_rm(path, expected=None):
    path = os.path.expanduser(path or "")
    if not path or not os.path.exists(path):
        raise RpcError("路径不存在: %s" % path)
    if expected and file_token(os.lstat(path)) != expected:
        raise RpcError("所选文件已变化，请刷新后重试")
    if os.path.isdir(path):
        shutil.rmtree(path)
    else:
        os.remove(path)
    return {"removed": os.path.abspath(path)}


def cmd_rename(path, to):
    path = os.path.expanduser(path or "")
    to = os.path.expanduser(to or "")
    if not path or not to:
        raise RpcError("源路径或目标路径为空")
    if not os.path.exists(path):
        raise RpcError("路径不存在: %s" % path)
    if os.path.exists(to):
        raise RpcError("目标已存在: %s" % to)
    parent = os.path.dirname(os.path.abspath(to))
    if parent and not os.path.isdir(parent):
        os.makedirs(parent, exist_ok=True)
    os.rename(path, to)
    return {"from": os.path.abspath(path), "to": os.path.abspath(to)}


def cmd_mkdir(path):
    if not path:
        raise RpcError("路径为空")
    os.makedirs(os.path.expanduser(path), exist_ok=True)
    return {"path": os.path.abspath(os.path.expanduser(path))}


def cmd_lock():
    if IS_WIN:
        subprocess.run(
            ["rundll32.exe", "user32.dll,LockWorkStation"],
            creationflags=_no_window_flags(),
        )
        return {"locked": True}
    raise RpcError("锁屏仅支持 Windows 接收端")


def cmd_power(action):
    action = (action or "").lower()
    table = {
        "shutdown": ["shutdown", "/s", "/t", "0"],
        "restart": ["shutdown", "/r", "/t", "0"],
        "logoff": ["shutdown", "/l"],
        "sleep": ["rundll32.exe", "powrprof.dll,SetSuspendState", "0,1,0"],
    }
    if action not in table:
        raise RpcError("不支持的电源操作: %s" % action)
    if not IS_WIN:
        raise RpcError("电源操作仅支持 Windows 接收端")
    subprocess.Popen(table[action], creationflags=_no_window_flags())
    return {"action": action}


def cmd_clip(action, text=""):
    if not IS_WIN:
        raise RpcError("剪贴板仅支持 Windows 接收端")
    if action == "get":
        r = run_exec("Get-Clipboard -Raw", shell="powershell", timeout=15)
        return {"text": r["out"].rstrip("\r\n")}
    if action == "set":
        payload = base64.b64encode(text.encode("utf-8")).decode("ascii")
        run_exec(
            "Set-Clipboard -Value ([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('%s')))"
            % payload,
            shell="powershell",
            timeout=15,
        )
        return {"text": text}
    raise RpcError("action 需为 get 或 set")


def cmd_ps(filter_text=""):
    """列出进程。Windows 用 tasklist 拿 PID/内存/会话，再按需附加窗口标题。"""
    needle = (filter_text or "").strip().lower()
    if IS_WIN:
        r = run_exec("tasklist /fo csv /nh", shell="cmd", timeout=30)
        items = []
        for row in r["out"].splitlines():
            row = row.strip()
            if not row:
                continue
            parts = [p.strip().strip('"') for p in row.split('","')]
            if len(parts) < 5:
                continue
            name, pid, session, sess_no, mem = parts[0], parts[1], parts[2], parts[3], parts[4]
            if not pid.isdigit():
                continue
            if needle and needle not in name.lower() and needle != pid:
                continue
            items.append(
                {
                    "name": name,
                    "pid": int(pid),
                    "session": session,
                    "mem": mem,
                    "mem_bytes": _parse_mem(mem),
                }
            )
        items.sort(key=lambda x: (-x["mem_bytes"], x["pid"]))
        return {
            "items": items,
            "total": len(items),
            "count": len(items),
            "self_pid": os.getpid(),
            "admin": is_admin(),
        }

    r = run_exec("ps -eo pid,rss,comm --sort=-rss", shell="sh", timeout=20)
    items = []
    for row in r["out"].splitlines()[1:]:
        parts = row.split(None, 2)
        if len(parts) < 3 or not parts[0].isdigit():
            continue
        name = parts[2].strip()
        if needle and needle not in name.lower() and needle != parts[0]:
            continue
        items.append(
            {
                "name": name,
                "pid": int(parts[0]),
                "session": "",
                "mem": human_size(int(parts[1]) * 1024),
                "mem_bytes": int(parts[1]) * 1024,
            }
        )
    return {"items": items, "total": len(items), "count": len(items), "self_pid": os.getpid(), "admin": is_admin()}


def _parse_mem(text):
    """tasklist 的内存列是 '12,345 K' 这类本地化格式。"""
    digits = "".join(ch for ch in str(text) if ch.isdigit())
    if not digits:
        return 0
    return int(digits) * 1024


def cmd_kill(pid, force=True):
    try:
        pid = int(pid)
    except Exception:
        raise RpcError("pid 非法")
    # 负数在 POSIX 下表示进程组，会把接收端所在的整组一起杀掉，必须拦住
    if pid <= 1 or pid == os.getpid():
        raise RpcError("拒绝结束该进程（系统进程或接收端自身）", 8)
    if IS_WIN:
        argv = ["taskkill", "/PID", str(pid)] + (["/F"] if force else [])
        r = subprocess.run(argv, stdin=DEVNULL_IN, capture_output=True,
                           creationflags=_no_window_flags())
        text = decode_bytes(r.stdout + r.stderr).strip()
        if r.returncode != 0:
            raise RpcError(text or ("结束进程失败，退出码 %d" % r.returncode), 9)
        log.info("已结束进程 pid=%s", pid)
        return {"pid": pid, "killed": True, "out": text}
    try:
        os.kill(pid, 9 if force else 15)
    except ProcessLookupError:
        raise RpcError("进程不存在: %d" % pid, 9)
    except PermissionError:
        raise RpcError("权限不足，无法结束 pid %d" % pid, 9)
    log.info("已结束进程 pid=%s", pid)
    return {"pid": pid, "killed": True}


from remote_features import RemoteFeatures
from system_controls import audio_request
from device_management import DeviceManager
from file_actions import file_request
from desktop_apps import apps_request
from command_queue import CommandQueue
from recordings import Recordings
from gestures import Gestures
from app_locks import AppLocks
from app_catalog import AppCatalog
from file_locks import FileLocks
from announcements import Announcements
from global_delays import GlobalDelays
from app_freeze import AppFreeze
from wallpaper import Wallpaper
from registry_editor import RegistryEditor
from task_manager import TaskManager
from browser_control import browser_request
from script_runner import ScriptRunner
from privacy_devices import PrivacyDevices
from camera_alerts import CameraAlerts
from placeholder_files import PlaceholderFiles
from file_jobs import FileJobs, file_token
from file_schedule import FileSchedule
from file_search import FileSearch
from local_upgrade import LocalUpgrade, process_birth
from startup_network import StartupNetwork, WindowsStartupNetwork
from network_management import NetworkManagement, WindowsNetwork
from app_control import AppControl
from dates_batch import BatchDates
from self_manage import SelfManage
from maintenance_diagnostics import MaintenanceDiagnostics
from kernel_stats import kernel_stats
from tunnel import Tunnel
import weakref
_connections=weakref.WeakSet()
_connections_lock=threading.RLock()

def upgrade_busy():
    if _global_delays.busy():return "请先完成或取消全局延迟任务"
    if _network_management.busy():return "请等待网络更改、蓝牙配对或热点定时任务完成（或取消定时）后更新"
    with _startup_network.lock:
        if _startup_network.job and _startup_network.job["status"] == "running":return "请等待启动与网络设置完成后更新"
    with _connections_lock:connections=list(_connections)
    if any(st.uploads or st.downloads for st in connections):return "请先完成或取消手机文件传输"
    for manager in (_placeholders,_file_jobs,_file_schedule):
        with manager.lock:
            if any(not job["done"].is_set() for job in manager.jobs.values()):return "请先完成或取消文件任务、占位文件和延迟文件操作"
    with _recordings.lock:
        if any(job["data"]["status"] in ("starting","recording","stopping") for job in _recordings.jobs.values()):return "请先停止录制并等待文件封装完成"
    with _scripts.lock:
        if any("finished" not in job["data"] for job in _scripts.jobs.values()):return "请先停止运行中的脚本"
    with _commands.lock:
        if any("finished" not in job for job in _commands.batches.values()):return "请先取消或完成延迟命令"
    # Worker exit/EOF restores held suspension counts before package replacement.
    return None

_upgrade_exit_ready=threading.Event()
_tcp_listener=None

def upgrade_stop():
    # Disconnect sockets first; release every input lease before the old process
    # exits. The independent installer waits on this exact process handle.
    STOP.set()
    try:
        listener=_tcp_listener
        if listener is not None:
            try:listener.shutdown(socket.SHUT_RDWR)
            except OSError:pass
            listener.close()
        with _connections_lock:connections=list(_connections)
        for state in connections:
            if state.sock is not None:
                try:state.sock.shutdown(socket.SHUT_RDWR)
                except OSError:pass
                try:state.sock.close()
                except OSError:pass
        for state in connections:
            try:state.close_transfers()
            except Exception:log.exception("升级前释放连接资源失败")
        _app_freeze.close()
        _tunnel.stop()
        _app_control.close()
    finally:
        cleanup_pid()
        _upgrade_exit_ready.set()
        os._exit(0)

_capture_dir = os.path.dirname(sys.executable) if getattr(sys, "frozen", False) else os.path.dirname(os.path.abspath(__file__))

def prepare_usb_disconnect(device):
    import ntpath
    roots = [ntpath.normpath(p).casefold().rstrip("\\") + "\\" for p in device.get("paths", []) if isinstance(p, str) and p]
    for protected in (_capture_dir, sys.executable, APP_DIR):
        location = ntpath.normpath(str(protected)).casefold().rstrip("\\") + "\\"
        if any(location.startswith(root) for root in roots):
            raise ValueError("接收端或恢复记录位于此 USB 设备，请移到本机磁盘后再断开")
    _placeholders.stop_for_device(device)
    _file_schedule.stop_for_device(device)
    _global_delays.stop_for_device(device)
    _file_jobs.stop_for_device(device)
    _file_search.stop_for_device(device)

_remote = RemoteFeatures(RpcError, log, os.path.join(_capture_dir, "LanCmdCapture.exe"))
_devices = DeviceManager(os.path.join(APP_DIR, "device-policy.json"), is_admin,
                         before_disconnect=prepare_usb_disconnect)
_commands = CommandQueue(lambda line, shell: run_exec(line, shell, None, 300))
_recordings = Recordings(os.path.join(APP_DIR, "recordings"), os.path.join(_capture_dir, "LanCmdRecord.exe"))
_gestures = Gestures(_remote)
_app_locks = AppLocks(os.path.join(APP_DIR,"app-locks.json"),protected=(_capture_dir,sys.executable))
_registry = RegistryEditor(os.path.join(APP_DIR,"registry-backups"))
_tasks = TaskManager(protected=(_capture_dir,))
from privilege import Privilege, enable_debug_privilege
_privilege = Privilege(is_admin, _capture_dir, APP_DIR)
_app_catalog = AppCatalog(_app_locks._target,protected=(_capture_dir,sys.executable,APP_DIR,os.environ.get("SystemRoot",r"C:\Windows")))
_app_runtime = AppCatalog(_app_locks._target,protected=(_capture_dir,sys.executable,APP_DIR,os.environ.get("SystemRoot",r"C:\Windows")),runtime=True,labels=_app_catalog)
_file_locks = FileLocks(os.path.join(APP_DIR,"file-locks.json"),protected=(_capture_dir,sys.executable,APP_DIR),worker=False)
_announcements = Announcements()
_app_freeze = AppFreeze()
_wallpaper = Wallpaper(os.path.join(APP_DIR,"wallpapers"))
_scripts = ScriptRunner()
from contextlib import contextmanager, nullcontext

@contextmanager
def privacy_device_guard(item):
    kind=item["kind"]
    with _remote.camera_guard() if kind=="camera" else nullcontext({}) as shared:
        with _recordings.device_guard(kind) as recorded:
            yield dict(shared,**recorded)

_privacy_devices = PrivacyDevices(is_admin,device_guard=privacy_device_guard)
_camera_alerts = CameraAlerts(_remote.backend.capture_exe)
_placeholders = PlaceholderFiles()
_file_jobs = FileJobs(os.path.join(APP_DIR,"file-jobs.json"),protected=(_capture_dir,APP_DIR,os.environ.get("SystemRoot")))


_file_search = FileSearch(os.path.join(APP_DIR,"file-search"))
_updates=LocalUpgrade(_capture_dir,os.path.join(APP_DIR,"upgrade"),BUILD_VERSION,upgrade_busy,upgrade_stop,_app_freeze.prepare_upgrade,display_version=VERSION)
_startup_network=StartupNetwork(_capture_dir,WindowsStartupNetwork(_capture_dir,is_admin,
    lambda:(load_cfg()["port"],load_cfg()["discovery_port"]),_netsh),log)
_network_management=NetworkManagement(WindowsNetwork(os.path.join(APP_DIR,'hotspot-blocks.json')),
    keepalive_path=os.path.join(APP_DIR,'hotspot-keepalive.json') if IS_WIN else None)
_app_control=AppControl(APP_DIR,RpcError,log)
_dates=BatchDates(APP_DIR,_capture_dir,RpcError,log)
_tunnel=Tunnel(os.path.join(APP_DIR,"tunnel.json"),_capture_dir,RpcError,log,local_port=DEF_TCP_PORT)


def _self_stop():
    """Self-maintenance is about to run: release everything this process holds."""
    for step in (_app_control.close,_tunnel.stop,cleanup_pid):
        try:step()
        except Exception:log.exception("自我维护前释放资源失败")
    log.warning("自我维护：本进程退出，改由助手继续（改名会重新启动，删除后不会）")
    os._exit(0)


_self_manage=SelfManage(_capture_dir,APP_DIR,os.getpid(),RpcError,log,stopper=_self_stop)
_maintenance_diagnostics=MaintenanceDiagnostics(_capture_dir,_dates.folder,
    Path(os.environ.get("LOCALAPPDATA") or os.environ.get("XDG_STATE_HOME") or os.path.expanduser("~"))/"LanCmdMaintenance",os.getpid())


def remote_capabilities():
    features = ["storage", "file_preview", "zip_extract", "commands", "text_editor"]
    if IS_WIN:
        features.extend(["message", "input", "pointer", "audio", "local_input", "devices", "apps", "file_open", "touch_pause", "gestures", "cursor_visibility", "cursor_visibility_verified", "cursor_visibility_input_queue", "native_touch", "native_touch_hold"])
        features.extend(["announcements","announcement_layout","announcement_speed","global_delays","app_runtime","file_locks","app_locks","app_catalog","app_freeze","app_freeze_jobs","app_close","force_delete","startup_network","network_management","network_device_state","hotspot_client_access","hotspot_adapter_selection","network_password","network_batch","hotspot_timer","wallpaper","local_upgrade","registry","tasks","browser","scripts","privacy_devices","placeholders","file_jobs","file_resize","file_sources","usb_connection","file_schedule","office_documents","privacy_device_recovery","file_search","placeholders_fast","placeholders_modes","usb_connection_fallback"])
        features.extend(["app_control","app_control_bind","app_hidden","dates_batch","self_manage","self_rename","self_delete","tunnel","file_properties_readonly","maintenance_diagnostics"])
        features.extend(["hotspot_keepalive", "hotspot_entry_hiding", "kernel_stats", "high_privilege"])
        if os.path.isfile(_recordings.executable):
            features.extend(["recordings","panorama_recording","system_audio_recording"])
        if os.path.isfile(_remote.backend.capture_exe):
            features.extend(["screen", "camera", "camera_alerts"])
    # session_seconds 为 None 表示共享会话不设时长上限
    return {"version": VERSION, "build_version": BUILD_VERSION, "release_tag": RELEASE_TAG, "features": features, "session_seconds": None}


def cmd_audio(q):
    if not IS_WIN:
        raise RpcError("音量调节仅支持 Windows")
    return audio_request(q, RpcError)


HANDLERS = {
    "capabilities": lambda q, st: remote_capabilities(),
    "storage": lambda q, st: cmd_storage(),
    "session": _remote.session,
    "screen": lambda q, st: _remote.frame(q, st, "screen"),
    "camera": lambda q, st: _remote.frame(q, st, "camera"),
    "input": _remote.keyboard,
    "pointer": _remote.pointer,
    "touch": _remote.touch,
    "cursor": _remote.cursor,
    "local_input": _remote.local_input,
    "audio": lambda q, st: cmd_audio(q),
    "devices": lambda q, st: _devices.request(q, RpcError),
    "files": lambda q, st: file_request(q, RpcError),
    "apps": lambda q, st: apps_request(q, RpcError),
    "commands": lambda q, st: _commands.request(q, st, RpcError),
    "recordings": lambda q, st: _recordings.request(q, st, RpcError),
    "gestures": lambda q, st: _gestures.request(q, st, RpcError),
    "file_locks": lambda q, st: _file_locks.request(q,RpcError),
    "app_locks": lambda q, st: _app_locks.request(q,RpcError),
    "app_catalog": lambda q, st: _app_catalog.request(q,RpcError),
    "app_runtime": lambda q, st: _app_runtime.request(q,RpcError),
    "app_freeze": lambda q, st: _app_freeze.request(q,st,RpcError),
    "wallpaper": lambda q, st: _wallpaper.request(q,RpcError),
    "upgrade": lambda q, st: _updates.request(q,RpcError),
    "registry": lambda q, st: _registry.request(q,RpcError),
    "tasks": lambda q, st: _tasks.request(q,RpcError),
    "browser": lambda q, st: browser_request(q,RpcError),
    "scripts": lambda q, st: _scripts.request(q,st,RpcError),
    "privacy_devices": lambda q, st: _privacy_devices.request(q,RpcError),
    "privilege": lambda q, st: _privilege.request(q, RpcError),
    "camera_alerts": lambda q, st: _camera_alerts.request(q, st, RpcError),
    "placeholders": lambda q, st: _placeholders.request(q,st,RpcError),
    "file_search": lambda q,st: _file_search.request(q,st,RpcError),
    "file_jobs": lambda q, st: _file_jobs.request(q,st,RpcError),
    "startup_network": lambda q, st: _startup_network.request(q,RpcError),
    "network": lambda q, st: _network_management.request(q,st.client_id,RpcError),
    "app_control": lambda q, st: _app_control.request(q,st),
    "dates_batch": lambda q, st: _dates.request(q,st,RpcError),
    "self_manage": lambda q, st: _self_manage.request(q,st),
    "maintenance_diagnostics": lambda q, st: _maintenance_diagnostics.request(q,RpcError),
    "kernel_stats": lambda q, st: kernel_stats(q, RpcError),
    "tunnel": lambda q, st: _tunnel.request(q,st),
    "announcements": lambda q,st: _announcements.request(q,st,RpcError),
    "message": _remote.message,
    "info": lambda q, st: cmd_info(),
    "exec": lambda q, st: run_exec(
        q.get("line", ""), q.get("shell", "cmd"), q.get("cwd"), q.get("timeout")
    ),
    "ls": lambda q, st: cmd_ls(q.get("path", "")),
    "get": lambda q, st: cmd_get(q.get("path", ""), q.get("max")),
    "put": lambda q, st: cmd_put(q.get("path", ""), q.get("data", ""), q.get("overwrite", True)),
    "upload": cmd_upload,
    "download": cmd_download,
    "rm": lambda q, st: cmd_rm(q.get("path", ""), q.get("file_id")),
    "mkdir": lambda q, st: cmd_mkdir(q.get("path", "")),
    "rename": lambda q, st: cmd_rename(q.get("path", ""), q.get("to", "")),
    "screenshot": lambda q, st: _remote.frame(q, st, "screen"),
    "lock": lambda q, st: cmd_lock(),
    "power": lambda q, st: cmd_power(q.get("action", "")),
    "clip": lambda q, st: cmd_clip(q.get("action", "get"), q.get("text", "")),
    "ps": lambda q, st: cmd_ps(q.get("filter", "")),
    "kill": lambda q, st: cmd_kill(q.get("pid"), q.get("force", True)),
}
_file_schedule = FileSchedule(lambda command, params, state: HANDLERS[command](params,state))
HANDLERS["file_schedule"] = lambda q,st: _file_schedule.request(q,st,RpcError)

def execute_delayed(command,params,state):
    with _updates.operation(command):
        result=HANDLERS[command](params,state)
        return result if isinstance(result,dict) else dict(result=result)

_global_delays=GlobalDelays(os.path.join(APP_DIR,"global-delays.json"),execute_delayed)
HANDLERS["delays"]=lambda q,st:_global_delays.request(q,st,RpcError)



# ---------------------------------------------------------------- 连接登记与授权


def load_pairs():
    # A corrupt or temporarily inaccessible store must never look like a new installation.
    try:
        with io.open(PAIR_PATH, "r", encoding="utf-8-sig") as stream:
            data = json.load(stream)
        if not isinstance(data, dict):
            raise ValueError("invalid pairing store")
        return data
    except FileNotFoundError:
        return {}
    except (OSError, ValueError) as exc:
        raise RpcError("电脑端 paired.json 无法读取，已保留原文件，请检查权限或恢复备份", 503) from exc


def save_pairs(pairs):
    save_json(PAIR_PATH, pairs)


class ClientState(object):
    """一条连接的上下文，文件传输会话挂在连接上，断开即回收。"""

    def __init__(self, sock, addr):
        self.sock = sock
        self.addr = addr
        self.peer = addr[0]
        self.authorized = False
        self.challenge = None
        self.client_id = ""
        self.client_name = ""
        self.token = ""
        self.uploads = {}
        self.downloads = {}
        self.last_active = time.time()
        with _connections_lock:_connections.add(self)

    def touch(self):
        self.last_active = time.time()

    def close_transfers(self):
        _camera_alerts.close(self)
        _remote.close(self)
        for table in (self.uploads, self.downloads):
            for s in list(table.values()):
                try:
                    s["fh"].close()
                except Exception:
                    pass
                part = s.get("part")
                if part and not s.get("done"):
                    try:
                        os.remove(part)
                    except OSError:
                        pass
            table.clear()


# ---------------------------------------------------------------- 网络层

def read_frame(f):
    line = f.readline(MAX_LINE)
    if not line:
        return None
    if not line.endswith(b"\n") and len(line) >= MAX_LINE:
        raise ProtocolError("单帧超过 %d 字节" % MAX_LINE)
    try:
        obj = json.loads(line.decode("utf-8"))
    except Exception as e:
        raise ProtocolError("非法 JSON: %s" % e)
    if not isinstance(obj, dict):
        raise ProtocolError("帧必须是 JSON 对象")
    return obj


def write_frame(f, obj):
    data = json.dumps(obj, ensure_ascii=False, separators=(",", ":"))
    f.write(data.encode("utf-8") + b"\n")
    f.flush()


# Existing phones keep their saved keys across upgrades. Possession must still
# be verified before a connection can use any command.


def _pairing_key(record):
    if not isinstance(record, dict):
        return ""
    key = record.get("token")
    if not isinstance(key, str):
        return ""
    if record.get("approved") is True and re.fullmatch(r"lc2-[0-9a-f]{64}", key):
        return key
    if "approved" not in record and re.fullmatch(r"[0-9a-f]{32}", key):
        return key
    return ""


_pair_prompt = threading.Lock()
_next_pair_prompt = 0.0


def _confirm_pairing(peer, cid, replacing):
    title = "LanCmd · 确认设备配对"
    action = "替换该设备原有的连接凭据" if replacing else "登记新设备"
    message = (f"请求{action}\n来源地址　{peer}\n设备编号　{cid[-8:]}\n\n"
               "允许这台设备远程控制电脑并在以后自动重连吗？\n"
               "权限包括执行命令、管理文件、使用摄像头和控制屏幕。\n\n"
               "仅在你正在连接且手机编号相符时选择“是”。60 秒内未确认将拒绝。")
    if not IS_WIN:
        if not sys.stdin or not sys.stdin.isatty():
            return False
        print(message, "请输入 YES 确认。", flush=True)
        import select
        return bool(select.select([sys.stdin], [], [], 60)[0]) and sys.stdin.readline().strip() == "YES"
    from ctypes import wintypes as wt
    ask = ctypes.WinDLL("wtsapi32", use_last_error=True).WTSSendMessageW
    ask.argtypes = [wt.HANDLE, wt.DWORD, wt.LPWSTR, wt.DWORD, wt.LPWSTR, wt.DWORD,
                    wt.DWORD, wt.DWORD, ctypes.POINTER(wt.DWORD), wt.BOOL]
    ask.restype = wt.BOOL
    answer = wt.DWORD()
    # Current session, Yes/No, warning icon, default No. Failure and timeout deny.
    ok = ask(None, 0xffffffff, title, len(title.encode("utf-16-le")),
             message, len(message.encode("utf-16-le")), 0x4 | 0x30 | 0x100, 60,
             ctypes.byref(answer), True)
    return bool(ok and answer.value == 6)


def _enroll(state, cid, name, previous):
    global _next_pair_prompt
    if not _pair_prompt.acquire(blocking=False):
        raise RpcError("电脑正在确认配对，请稍后重试", 429)
    try:
        if time.monotonic() < _next_pair_prompt:
            raise RpcError("配对尚未获准，请稍后在电脑上确认", 429)
        _next_pair_prompt = time.monotonic() + 15
        if not _confirm_pairing(state.peer, cid, previous is not None):
            _next_pair_prompt = time.monotonic() + 60
            raise RpcError("电脑拒绝或配对超时，未更改凭据", 403)
        # Do not hold the store lock during a human decision. Re-check the
        # record afterwards so a concurrent reset or enrollment wins.
        with _pair_lock:
            pairs = load_pairs()
            if pairs.get(cid) != previous:
                raise RpcError("连接记录已变化，请重新连接", 409)
            key = "lc2-" + secrets.token_hex(32)
            pairs[cid] = dict(approved=True, name=name, peer=state.peer, token=key,
                              paired_at=int(time.time()))
            save_pairs(pairs)
        return key
    finally:
        _pair_prompt.release()


def _handle_hello(state, req, cfg):
    if state.client_id:
        state.authorized = False
        state.close_transfers()
        state.client_id = state.client_name = state.token = ""
    pending, state.challenge = state.challenge, None
    cid = req.get("client_id")
    if not isinstance(cid, str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,128}", cid):
        raise RpcError("设备编号无效", 400)
    name = str(req.get("client") or "安卓设备")[:64]
    if req.get("expected_uuid") and req["expected_uuid"] != machine_uuid():
        raise RpcError("目标电脑标识不一致，请刷新电脑列表", 409)
    with _pair_lock:
        record = load_pairs().get(cid)
        key = _pairing_key(record)
    response = dict(ok=True, paired=True, agent=cfg["name"], agent_id=machine_id(),
                    uuid=machine_uuid())
    if req.get("pairing") != 2:
        # Older phones send their original key. Support existing records only.
        supplied = req.get("token")
        if (req.get("pairing") is not None or not key or not re.fullmatch(r"[0-9a-f]{32}", key)
                or not isinstance(supplied, str) or not re.fullmatch(r"[0-9a-f]{32}", supplied)
                or not hmac.compare_digest(key, supplied)):
            raise RpcError("连接凭据无效，新设备请更新手机端后重新连接", 426)
        response.update(fresh=False, token=key)
    elif "proof" in req:
        proof = req.get("proof")
        if (not key or not pending or pending[0] != cid or time.monotonic() > pending[2]
                or not isinstance(proof, str) or not re.fullmatch(r"[0-9a-f]{64}", proof)):
            raise RpcError("连接凭据验证已失效，请重新连接", 401)
        expected = hmac.new(key.encode("ascii"), pending[1].encode("ascii"), hashlib.sha256).hexdigest()
        if not hmac.compare_digest(expected, proof):
            raise RpcError("连接凭据不符，请在手机的电脑列表中打开详情，选择重新配对", 403)
        response["fresh"] = False
    elif req.get("resume_only") is True and (not key or req.get("resume") is not True
                                             or req.get("replace_pairing") is True):
        raise RpcError("连接凭据已失效，请重新连接主会话", 401)
    elif key and req.get("resume") is True and req.get("replace_pairing") is not True:
        # One-use challenge, bound to this TCP connection. No authorization yet.
        nonce = secrets.token_hex(32)
        state.challenge = (cid, nonce, time.monotonic() + 15)
        return dict(ok=False, challenge=nonce, ecode=401, error="请验证连接凭据")
    else:
        key = _enroll(state, cid, name, record)
        response.update(fresh=True, token=key)
    state.client_id, state.client_name, state.token = cid, name, key
    state.authorized = True
    log.info("设备%s %s", "登记" if response["fresh"] else "重连", state.peer)
    return response


def serve_client(sock, addr, cfg):
    global CLIENT_COUNT
    state = ClientState(sock, addr)
    sock.settimeout(None)   # 不设空闲超时，连接一直保持
    try:
        rf = sock.makefile("rb")
        wf = sock.makefile("wb")
        while True:
            try:
                req = read_frame(rf)
            except ProtocolError as e:
                # 坏帧只回一条错误，不断开连接：客户端还能继续用
                log.warning("坏帧 %s: %s", state.peer, e)
                try:
                    write_frame(wf, {"id": None, "ok": False, "error": str(e)})
                except Exception:
                    break
                continue
            if req is None:
                break
            rid = req.get("id")
            cmd = str(req.get("cmd") or "")
            try:
                if cmd == "hello":
                    if _updates.draining:
                        write_frame(wf,{"id":rid,"ok":False,"error":"接收端正在升级，请等待重连","ecode":503})
                        break
                    resp = _handle_hello(state, req, cfg)
                    resp["id"] = rid
                    write_frame(wf, resp)
                    if not resp.get("ok") and not state.challenge:
                        break
                    continue

                if not state.authorized:
                    raise RpcError("未授权，请先握手", 401)

                if cmd == "ping":
                    write_frame(wf, {"id": rid, "ok": True, "ts": int(time.time() * 1000)})
                    continue

                if cmd == "agent":
                    action = req.get("action")
                    if action == "status":
                        write_frame(
                            wf,
                            {
                                "id": rid,
                                "ok": True,
                                "name": cfg["name"],
                                "ver": VERSION,
                                "uptime_s": int(time.time() - START_TS),
                                "clients": CLIENT_COUNT,
                            },
                        )
                        continue
                    if action == "stop":
                        write_frame(wf, {"id": rid, "ok": True, "stopping": True})
                        log.info("收到停止指令，退出")
                        cleanup_pid()
                        threading.Timer(0.4, lambda: os._exit(0)).start()
                        return
                    raise RpcError("未知 agent 动作")

                handler = HANDLERS.get(cmd)
                if handler is None:
                    raise RpcError("未知命令: %s" % cmd)
                log.info("%s <- %s", state.client_name or state.peer, cmd)
                state.touch()
                with _updates.operation(cmd):
                    queued = _global_delays.intercept(cmd,req,state,RpcError)
                    result = queued if queued is not None else handler(req, state)
                resp = {"id": rid, "ok": True}
                resp.update(result if isinstance(result, dict) else {"result": result})
                write_frame(wf, resp)
            except RpcError as e:
                write_frame(wf, {"id": rid, "ok": False, "error": e.message, "ecode": e.code})
            except ProtocolError as e:
                try:
                    write_frame(wf, {"id": rid, "ok": False, "error": str(e)})
                except OSError:
                    break
            except OSError as e:
                # 文件系统类错误属于可预期失败，不打完整堆栈
                log.warning("命令 IO 错误 cmd=%s: %s", cmd, e)
                try:
                    write_frame(wf, {"id": rid, "ok": False,
                                     "error": "IO 错误: %s" % e})
                except OSError:
                    break
            except Exception as e:
                log.exception("命令执行异常 cmd=%s", cmd)
                try:
                    write_frame(wf, {"id": rid, "ok": False, "error": "%s: %s" % (type(e).__name__, e)})
                except OSError:
                    # 对端已断开，回包发不出去很正常，直接结束这条连接
                    log.info("回包失败，连接可能已断开: %s", cmd)
                    break
    except (socket.timeout, ConnectionResetError, BrokenPipeError, OSError):
        pass
    except Exception:
        log.exception("会话异常")
    finally:
        try:
            state.close_transfers()
        except Exception:
            log.exception("清理传输会话失败")
        try:
            sock.close()
        except Exception:
            pass
        with _conn_lock:
            CLIENT_COUNT = max(0, CLIENT_COUNT - 1)


CLIENT_COUNT = 0
_conn_lock = threading.Lock()
START_TS = time.time()
STOP = threading.Event()


def enable_keepalive(sock, idle=30, intvl=10, cnt=3):
    """让内核探测半开连接：手机断网/待机后 60s 内即可判定失效，不会一直挂着。"""
    try:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_KEEPALIVE, 1)
    except OSError:
        return
    for opt, val in (
        ("TCP_KEEPIDLE", idle),
        ("TCP_KEEPINTVL", intvl),
        ("TCP_KEEPCNT", cnt),
    ):
        if hasattr(socket, opt):
            try:
                sock.setsockopt(socket.IPPROTO_TCP, getattr(socket, opt), val)
            except OSError:
                pass
    if IS_WIN and hasattr(socket, "SIO_KEEPALIVE_VALS"):
        try:
            sock.ioctl(socket.SIO_KEEPALIVE_VALS, (1, idle * 1000, intvl * 1000))
        except OSError:
            pass


def bind_listener(cfg, attempts=30):
    """端口被上一次实例占用时持续重试，避免重启失败导致接收端离线。"""
    last = None
    for i in range(attempts):
        srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        try:
            if IS_WIN and hasattr(socket, "SO_EXCLUSIVEADDRUSE"):
                try:
                    srv.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
                except OSError:
                    pass
            else:
                srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            srv.bind((cfg["bind"], int(cfg["port"])))
            srv.listen(32)
            return srv
        except OSError as e:
            last = e
            try:
                srv.close()
            except OSError:
                pass
            if i == 0:
                log.warning("端口 %s 暂不可用(%s)，持续重试", cfg["port"], e)
            time.sleep(min(2.0, 0.2 * (i + 1)))
    raise last


def tcp_server(cfg):
    global CLIENT_COUNT,_tcp_listener
    srv = bind_listener(cfg)
    _tcp_listener=srv
    ready=os.environ.pop("LANCMD_UPGRADE_READY",None)
    if ready:
        from local_upgrade import write_json
        health=dict(version=BUILD_VERSION,pid=os.getpid())
        nonce=os.environ.pop("LANCMD_UPGRADE_NONCE",None)
        if nonce:health["nonce"]=nonce
        write_json(ready,health)
        _updates.cleanup_after_start(ready)
    enable_keepalive(srv)
    log.info("TCP 监听 %s:%s", cfg["bind"], cfg["port"])
    while not STOP.is_set():
        try:
            sock, addr = srv.accept()
        except OSError as e:
            if STOP.is_set():
                break
            if e.errno == errno.EINTR:
                continue
            log.warning("accept 异常(%s)，1s 后继续", e)
            time.sleep(1.0)
            continue
        try:
            sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            enable_keepalive(sock)
        except OSError:
            pass
        log.info("新连接 %s:%s", addr[0], addr[1])
        with _conn_lock:
            CLIENT_COUNT += 1
        threading.Thread(target=serve_client, args=(sock, addr, cfg), daemon=True).start()
    try:
        srv.close()
    except OSError:
        pass


def udp_responder(cfg):
    port = int(cfg["discovery_port"])
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    if hasattr(socket, "SO_BROADCAST"):
        s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
    try:
        s.settimeout(2.0)
        s.bind(("0.0.0.0", port))
    except OSError as e:
        log.error("UDP 端口 %s 绑定失败: %s", port, e)
        return
    log.info("UDP 发现应答 0.0.0.0:%s", port)
    while not STOP.is_set():
        try:
            data, addr = s.recvfrom(4096)
        except socket.timeout:
            continue
        except OSError as e:
            if STOP.is_set():
                break
            log.warning("UDP 接收异常(%s)，继续", e)
            time.sleep(0.5)
            continue
        try:
            msg = json.loads(data.decode("utf-8", "replace"))
        except Exception:
            continue
        if not isinstance(msg, dict) or msg.get("app") != APP_ID:
            continue
        if msg.get("type") != "discover":
            continue
        reply = {
            "app": APP_ID,
            "v": 1,
            "type": "agent",
            "name": cfg["name"],
            "host": socket.gethostname(),
            "port": int(cfg["port"]),
            "os": platform.system(),
            "ver": VERSION,
            "id": machine_id(),
            "uuid": machine_uuid(),
            "auto_accept": False,
            "ips": lan_ips(include_virtual=True),
            "lan_ips": lan_ips(),
            "hotspot_ips": hotspot_ips(),
        }
        try:
            s.sendto(json.dumps(reply, ensure_ascii=False).encode("utf-8"), addr)
        except OSError:
            pass


# ---------------------------------------------------------------- 守护与退出


class Supervisor(object):
    """看护监听线程：任一循环意外退出就按退避重启，保证接收端长期在线。"""

    def __init__(self, cfg):
        self.cfg = cfg
        self.threads = {}

    def spawn(self, name, target):
        t = threading.Thread(target=self._guard, args=(name, target), name=name, daemon=True)
        t.start()
        self.threads[name] = t

    def _guard(self, name, target):
        backoff = 2.0
        while not STOP.is_set():
            started = time.time()
            try:
                target(self.cfg)
            except Exception:
                log.exception("%s 异常退出", name)
            if STOP.is_set():
                break
            if time.time() - started > 60:
                backoff = 2.0  # 稳定跑过一分钟，重置退避
            log.warning("%s 已退出，%.0fs 后重启", name, backoff)
            if STOP.wait(backoff):
                break
            backoff = min(30.0, backoff * 2)


def install_signal_handlers():
    def handler(signum, _frame):
        log.info("收到信号 %s，正在退出", signum)
        STOP.set()
        cleanup_pid()
        os._exit(0)

    for name in ("SIGTERM", "SIGINT", "SIGBREAK", "SIGHUP"):
        sig = getattr(signal, name, None)
        if sig is None:
            continue
        try:
            signal.signal(sig, handler)
        except (ValueError, OSError):
            pass


# ---------------------------------------------------------------- CLI


def cleanup_pid(expected=None):
    try:
        with io.open(PID_PATH,"r") as stream:current=int(stream.read().strip())
        if current!=(os.getpid() if expected is None else expected):return
        os.remove(PID_PATH)
    except (OSError,ValueError):
        pass


def _windows_receiver(pid, stop=False):
    """A process created after agent.pid was written cannot own that file."""
    from ctypes import wintypes as w
    if pid <= 4 or pid > 0xffffffff or pid == os.getpid():
        return False
    # Windows FILETIME uses 100 ns ticks from 1601 instead of Unix time.
    written = os.stat(PID_PATH).st_mtime_ns // 100 + 116444736000000000
    kernel = ctypes.WinDLL("kernel32", use_last_error=True)
    kernel.OpenProcess.argtypes = [w.DWORD, w.BOOL, w.DWORD]
    kernel.OpenProcess.restype = w.HANDLE
    kernel.CloseHandle.argtypes = [w.HANDLE]
    kernel.WaitForSingleObject.argtypes = [w.HANDLE, w.DWORD]
    access = 0x100000 | 0x1000  # SYNCHRONIZE | PROCESS_QUERY_LIMITED_INFORMATION
    if stop:
        access |= 0x0001  # PROCESS_TERMINATE
    handle = kernel.OpenProcess(access, False, pid)
    if not handle:
        if ctypes.get_last_error() == 87:  # ERROR_INVALID_PARAMETER: no such PID
            return False
        raise ctypes.WinError(ctypes.get_last_error())
    try:
        if int(process_birth(kernel, handle)) > written or kernel.WaitForSingleObject(handle, 0) != 258:
            return False
        if stop:
            # Use the handle we checked. A second lookup by PID can hit a different process.
            kernel.TerminateProcess.argtypes = [w.HANDLE, w.UINT]
            if not kernel.TerminateProcess(handle, 0):
                raise ctypes.WinError(ctypes.get_last_error())
            if kernel.WaitForSingleObject(handle, 5000) != 0:
                raise OSError("等待接收端停止超时")
        return True
    finally:
        kernel.CloseHandle(handle)


def _pid_alive(pid):
    if IS_WIN:
        return _windows_receiver(pid)
    if pid <= 1 or pid == os.getpid():
        return False
    try:
        os.kill(pid, 0)
        return True
    except Exception:
        return False


def do_status():
    running = False
    pid = None
    try:
        with io.open(PID_PATH, "r") as f:
            pid = int(f.read().strip())
        running = _pid_alive(pid)
    except Exception:
        pass
    print("LanCmd Agent v%s" % VERSION)
    print("配置: %s" % CFG_PATH)
    print("日志: %s" % LOG_PATH)
    print("状态: %s%s" % ("运行中" if running else "未运行", " (PID %s)" % pid if running else ""))
    cfg = load_cfg()
    print("监听: %s:%s  UDP:%s  授权: 首次登记和更换凭据需在电脑确认"
          % (cfg["bind"], cfg["port"], cfg["discovery_port"]))
    try:
        print("已登记设备: %d" % sum(bool(_pairing_key(item)) for item in load_pairs().values()))
    except RpcError as exc:
        print(exc.message)
    if running:
        print("已连接客户端: %d" % CLIENT_COUNT)
        print("本次运行: %s" % _human_duration(int(time.time() - START_TS)))
    return 0 if running else 1


def _human_duration(sec):
    d, rem = divmod(int(sec), 86400)
    h, rem = divmod(rem, 3600)
    m, s2 = divmod(rem, 60)
    if d:
        return "%d天%d小时" % (d, h)
    if h:
        return "%d小时%d分" % (h, m)
    if m:
        return "%d分%d秒" % (m, s2)
    return "%d秒" % s2


def do_stop():
    try:
        with io.open(PID_PATH, "r") as f:
            pid = int(f.read().strip())
    except Exception:
        print("未找到运行中的实例")
        return 1
    try:
        if IS_WIN:
            stopped = _windows_receiver(pid, stop=True)
        else:
            stopped = _pid_alive(pid)
            if stopped:
                os.kill(pid, signal.SIGTERM)
                time.sleep(0.6)
        if not stopped:
            print("未找到运行中的实例")
            return 1
        if IS_WIN or not _pid_alive(pid):
            cleanup_pid(pid)
        print("已停止 PID %s" % pid)
        return 0
    except Exception as e:
        print("停止失败: %s" % e)
        return 1


def do_reset_pairing():
    save_pairs({})
    print("已清除所有已登记设备")
    return 0


def autostart_command():
    if not IS_WIN:
        return None
    # 由 launcher.c 打出的 exe 启动时注入，指向 LanCmdAgent.exe 本体
    launcher = os.environ.get("LANCMD_EXE", "")
    if launcher and os.path.isfile(launcher):
        return '"%s"' % launcher
    if getattr(sys, "frozen", False):
        here = os.path.dirname(os.path.abspath(sys.executable))
        silent = os.path.join(here, "LanCmdAgent.exe")
        if os.path.isfile(silent):
            return '"%s"' % silent
        if IS_CTL_EXE:
            # 只有控制台版在场时也优先注册它，但那样会有黑窗口
            log.warning("未找到 LanCmdAgent.exe，将注册当前 exe（会弹控制台窗口）")
        return '"%s"' % os.path.abspath(sys.executable)
    pyw = os.path.join(os.path.dirname(sys.executable), "pythonw.exe")
    if not os.path.isfile(pyw):
        pyw = "pythonw.exe"
    return '"%s" "%s"' % (pyw, os.path.abspath(__file__))


def do_install_autostart():
    cmd = autostart_command()
    if not cmd:
        print("仅支持 Windows")
        return 1
    import winreg

    key = winreg.OpenKey(
        winreg.HKEY_CURRENT_USER,
        r"Software\Microsoft\Windows\CurrentVersion\Run",
        0,
        winreg.KEY_SET_VALUE,
    )
    winreg.SetValueEx(key, "LanCmdAgent", 0, winreg.REG_SZ, cmd)
    winreg.CloseKey(key)
    print("已加入开机自启: %s" % cmd)
    return 0


def do_uninstall_autostart():
    if not IS_WIN:
        print("仅支持 Windows")
        return 1
    import winreg

    try:
        key = winreg.OpenKey(
            winreg.HKEY_CURRENT_USER,
            r"Software\Microsoft\Windows\CurrentVersion\Run",
            0,
            winreg.KEY_SET_VALUE,
        )
        winreg.DeleteValue(key, "LanCmdAgent")
        winreg.CloseKey(key)
        print("已移除开机自启")
    except FileNotFoundError:
        print("未设置开机自启")
    return 0


USAGE = r"""LanCmd Agent v%s

后台用法（无窗口）:
    LanCmdAgent.exe                      启动接收端（首次登记和更换凭据需在电脑确认）

管理命令（用 LanCmdCtl.exe 才有输出）:
    LanCmdCtl.exe --recover-file-locks   本机管理员恢复文件锁原权限（保留备份）
    LanCmdCtl.exe --status               查看运行状态、端口、已登记设备
    LanCmdCtl.exe --stop                 停止接收端
    LanCmdCtl.exe --reset-pairing        清除所有已登记设备
    LanCmdCtl.exe --firewall-status      检查防火墙是否放行 47823/47824
    LanCmdCtl.exe --fix-firewall         放行端口（需管理员，会自动提权）
    LanCmdCtl.exe --remove-firewall      移除放行规则
    LanCmdCtl.exe --install-autostart    加入开机自启（注册表 HKCU\...\Run）
    LanCmdCtl.exe --uninstall-autostart  取消开机自启
    （首次登记或更换凭据需在电脑确认，之后使用凭据重连）

配置文件: %%APPDATA%%\LanCmd\agent.json
日志文件: %%APPDATA%%\LanCmd\agent.log
""" % VERSION


def main(argv):
    global _cfg_cache
    if "--announcement-worker" in argv:
        from announcements import worker_main
        return worker_main()
    if "--announcement-layout" in argv:
        from announcements import layout_main
        return layout_main()
    if "--cursor-worker" in argv:
        from cursor_visibility import worker_main
        return worker_main()
    if "--touch-worker" in argv:
        from touch_guard import worker_main
        return worker_main()
    if "--freeze-worker" in argv:
        from app_freeze import worker_main
        return worker_main()
    console = "--console" in argv or "-c" in argv
    ensure_dirs()

    if IS_CTL_EXE and (not argv or "--help" in argv or "-h" in argv):
        print(USAGE)
        return 0
    cfg = load_cfg()
    if "--auto-accept" in argv or "--no-auto-accept" in argv:
        print("旧参数已忽略，首次登记和更换凭据需在电脑确认")
        if "--set-only" in argv:
            return 0
    _cfg_cache = cfg
    setup_logging(console)

    if "--recover-file-locks" in argv:
        if not IS_WIN or not is_admin():
            print("File lock recovery requires a local elevated administrator console.")
            return 1
        try:
            with io.open(PID_PATH,"r") as stream:lock_pid=int(stream.read().strip())
        except (OSError,ValueError):lock_pid=None
        if lock_pid and _pid_alive(lock_pid):
            print("Stop the receiver with --stop before local file-lock recovery.")
            return 1
        results=_file_locks.recover()
        for item in results:print(json.dumps(item,ensure_ascii=True))
        return 0 if all(item["restored"] for item in results) else 1
    if "--status" in argv:
        return do_status()
    if "--stop" in argv:
        return do_stop()
    if "--reset-pairing" in argv:
        return do_reset_pairing()
    if "--fix-firewall" in argv:
        r = firewall_fix()
        if r.get("need_admin"):
            print("需要管理员权限，正在尝试提权…")
            if _elevate_self(["--fix-firewall"]):
                return 0
            print("提权被取消。请右键以管理员身份运行，或手动执行：")
            print("  netsh advfirewall firewall add rule name=LanCmd-TCP dir=in action=allow protocol=TCP localport=47823")
            print("  netsh advfirewall firewall add rule name=LanCmd-UDP dir=in action=allow protocol=UDP localport=47824")
            return 1
        for line in r.get("detail", []):
            print(" ", line)
        print("防火墙:", "已放行" if r.get("ok") else "仍未放行")
        return 0 if r.get("ok") else 1
    if "--remove-firewall" in argv:
        r = firewall_fix(remove=True)
        for line in r.get("detail", []):
            print(" ", line)
        return 0
    if "--firewall-status" in argv:
        st = firewall_status()
        print("防火墙放行:", "是" if st["ok"] else "否")
        for name, ok in st.get("rules", {}).items():
            print("  %-14s %s" % (name, "已放行" if ok else "未放行"))
        if st.get("block_inbound"):
            print("  !! 当前策略为「阻止所有入站连接」，放行规则会被覆盖")
            print("     请到 Windows 安全中心 → 防火墙和网络保护 → 当前网络，取消该选项")
        if not st["ok"]:
            print("\n修复：LanCmdCtl.exe --fix-firewall （需要管理员）")
        return 0 if st["ok"] else 1

    if "--install-autostart" in argv:
        return do_install_autostart()
    if "--uninstall-autostart" in argv:
        return do_uninstall_autostart()

    # 单实例保护。PID 可能已被系统分配给另一个进程。
    try:
        with io.open(PID_PATH, "r") as f:
            old = int(f.read().strip())
        if _pid_alive(old):
            print("已有实例运行中 PID %s" % old)
            return 0
    except (FileNotFoundError, ValueError):
        pass
    with io.open(PID_PATH, "w") as f:
        f.write(str(os.getpid()))

    install_signal_handlers()
    log.info("LanCmd Agent %s 启动 pid=%s name=%s（首次登记和更换凭据需在电脑确认）",
             VERSION, os.getpid(), cfg["name"])
    if console:
        print("LanCmd 接收端已启动：TCP %s  UDP %s（首次登记和更换凭据需在电脑确认）"
              % (cfg["port"], cfg["discovery_port"]))

    # 防火墙检测放到后台做：netsh 单次就要几百毫秒，
    # 放在主路径会把启动拖慢，导致启动脚本误判“没起来”。
    def _check_firewall_async():
        try:
            fw = firewall_status()
        except Exception as e:
            log.warning("防火墙检测失败: %s", e)
            return
        if fw.get("supported") and not fw["ok"]:
            if fw.get("block_inbound"):
                log.warning("防火墙策略为「阻止所有入站」，放行规则会被覆盖")
                if console:
                    print("提示：防火墙策略是「阻止所有入站连接」，即使加了放行规则也会被覆盖。")
                    print("      请到 Windows 安全中心 → 防火墙 → 当前网络，取消该选项。")
            else:
                log.warning("防火墙未放行 47823/47824，手机可能连不上（尤其开热点时）")
                if console:
                    print("提示：防火墙未放行 47823/47824。")
                    print("      手机连不上时，用管理员身份执行：LanCmdCtl.exe --fix-firewall")
        elif fw.get("supported"):
            log.info("防火墙规则已放行")

    threading.Thread(target=_check_firewall_async, daemon=True, name="fwcheck").start()
    _startup_network.boot()
    if IS_WIN:
        try:
            if is_admin() and enable_debug_privilege():
                log.info("已启用调试特权：管理员可结束更多系统进程")
        except Exception:
            log.exception("启用调试特权失败")
        threading.Thread(target=_network_management.keepalive.watch, daemon=True, name="hotspot-keepalive").start()
        # A previous run may have been killed while windows were hidden.
        try:
            _app_control.recover()
        except Exception:
            log.exception("恢复上次隐形的窗口失败")
    if _tunnel.cfg.get("enabled") and _tunnel.cfg.get("auto_start"):
        def _tunnel_boot():
            try:
                _tunnel.start()
            except Exception as exc:
                log.warning("公网穿透未能自动启动：%s", exc)
                if console:
                    print("公网穿透未能自动启动：%s" % exc)
        threading.Thread(target=_tunnel_boot, daemon=True, name="tunnel").start()
    if IS_WIN:_file_locks.start()

    sup = Supervisor(cfg)
    sup.spawn("tcp", tcp_server)
    sup.spawn("udp", udp_responder)

    try:
        while not STOP.wait(1.0):
            pass
    except KeyboardInterrupt:
        STOP.set()
    finally:
        if IS_WIN:_network_management.keepalive.close()
        if _updates.draining:_upgrade_exit_ready.wait(45)
        _file_locks.close()
        _announcements.close()
        _global_delays.close()
        _tunnel.stop()
        _app_control.close()
        cleanup_pid()
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
