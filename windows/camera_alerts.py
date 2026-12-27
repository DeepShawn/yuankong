"""Opt-in camera usage alerts. Each watch belongs to exactly one TCP connection."""
import hashlib
import ipaddress
import json
import os
import subprocess
import threading
import time


def devices(raw):
    # Enumeration order and friendly names are not unique or stable.
    if not isinstance(raw, list):
        raise ValueError("视频设备列表格式无效，请完整更新接收端")
    items = {}
    for entry in raw:
        if not isinstance(entry, dict):
            continue
        link = entry.get("link")
        if (not isinstance(link, str) or not link or len(link.encode("utf-8")) >= 8190
                or any(ord(c) < 32 for c in link)):
            continue
        ident = hashlib.sha256(link.casefold().encode("utf-8")).hexdigest()
        name = entry.get("name")
        items[ident] = (name if isinstance(name, str) and name else "摄像头", link)
    return items


class Watch:
    def __init__(self, device_id):
        self.device_id = device_id
        self.lock = threading.Lock()
        self.phase = "pending"
        self.active = False
        self.sequence = 0
        self.child = None
        self.last_poll = 0.0

    def update(self, event):
        with self.lock:
            if self.phase not in ("pending", "watching"):
                return
            if event == "ready":
                self.phase = "watching"
            elif event in ("active", "idle"):
                # Start() may synchronously report an already open camera.
                if event == "active" and not self.active:
                    self.sequence += 1
                self.active = event == "active"
            elif event in ("stopped", "denied", "missing", "unsupported", "error"):
                self.phase = event
                self.active = False

    def status(self):
        with self.lock:
            if self.phase in ("pending", "watching") and self.child and time.monotonic() - self.last_poll >= 5:
                try:
                    self.child.stdin.write(b".")
                    self.child.stdin.flush()
                    self.last_poll = time.monotonic()
                except (OSError, ValueError):
                    self.phase = "error"
            ready = self.phase == "watching"
            return dict(status=self.phase, device_id=self.device_id,
                        active=ready and self.active, sequence=self.sequence if ready else 0)

    def close(self):
        self.update("stopped")
        with self.lock:
            child, self.child = self.child, None
            if child:
                try:
                    child.stdin.close()
                except OSError:
                    pass
        if child:
            # EOF normally closes the native dialog within 500 ms. A stalled
            # driver must not leave a monitor or hold the single watch slot.
            try:
                child.wait(timeout=2)
            except subprocess.TimeoutExpired:
                try:
                    child.kill()
                except ProcessLookupError:
                    pass


class CameraAlerts:
    def __init__(self, executable):
        self.executable = executable
        self.slot = threading.Lock()
        self.next_prompt = 0.0

    def inventory(self):
        if os.name != "nt" or not os.path.isfile(self.executable):
            raise ValueError("请在 Windows 上使用包含新版 LanCmdCapture.exe 的完整接收端")
        result = subprocess.run([self.executable, "watch-list"], stdin=subprocess.DEVNULL,
                                capture_output=True, timeout=10, creationflags=subprocess.CREATE_NO_WINDOW)
        if result.returncode:
            raise ValueError("无法读取视频设备，请检查 Windows 媒体功能和接收端版本")
        return devices(json.loads(result.stdout.decode("utf-8")))

    def _monitor(self, watch, peer, link):
        try:
            # Only the verified OS device link is written to the child, never
            # a phone-supplied command, name or device path.
            with subprocess.Popen([self.executable, "watch", peer, watch.device_id[:8]], stdin=subprocess.PIPE,
                                  stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                  creationflags=subprocess.CREATE_NO_WINDOW) as child:
                try:
                    with watch.lock:
                        if watch.phase != "pending":
                            return
                        watch.child = child
                        child.stdin.write(link.encode("utf-8") + b"\n")
                        child.stdin.flush()
                    for line in child.stdout:
                        watch.update(line.decode("ascii").strip())
                finally:
                    watch.update("error")  # Unexpected EOF, preserve normal terminal states.
                    watch.close()
        except (OSError, ValueError, subprocess.SubprocessError):
            watch.update("error")
        finally:
            self.slot.release()

    def request(self, query, state, error):
        action = query.get("action", "list")
        allowed = {"cmd", "id", "action"}
        if action == "start":
            allowed.add("device_id")
        if set(query) - allowed:
            raise error("摄像头提醒参数无效")
        try:
            if action == "list":
                return dict(items=[dict(device_id=key, name=name)
                                   for key, (name, _) in self.inventory().items()])
            if action == "stop":
                self.close(state)
                return dict(status="stopped")
            if action == "status":
                watch = getattr(state, "camera_watch", None)
                return watch.status() if watch else dict(status="stopped")
            if action != "start":
                raise ValueError("未知摄像头提醒操作")
            ident = query.get("device_id")
            if not isinstance(ident, str) or len(ident) != 64:
                raise ValueError("请选择一台摄像头")
            if not self.slot.acquire(blocking=False):
                raise ValueError("此电脑已有提醒或确认请求，请先在电脑端停止")
            try:
                if time.monotonic() < self.next_prompt:
                    raise ValueError("请稍后重试，电脑端每 15 秒仅允许一次确认请求")
                source = self.inventory().get(ident)
                if source is None:
                    raise ValueError("此摄像头已断开，请刷新设备列表")
                peer = str(ipaddress.ip_address(state.peer))
                watch = Watch(ident)
                state.camera_watch = watch
                self.next_prompt = time.monotonic() + 15
                threading.Thread(target=self._monitor, args=(watch, peer, source[1]),
                                 name="camera-alerts", daemon=True).start()
            except Exception:
                self.slot.release()
                raise
            return watch.status()
        except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as exc:
            raise error(str(exc)) from exc

    @staticmethod
    def close(state):
        watch = getattr(state, "camera_watch", None)
        if watch:
            watch.close()
            state.camera_watch = None
