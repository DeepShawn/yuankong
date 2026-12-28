"""Hide the Windows mobile hotspot entry points without disabling the hotspot.

The Settings app page ``network-mobilehotspot`` follows the documented
SettingsPageVisibility policy. The Quick Actions toggle is the user's
``Microsoft.QuickAction.MobileHotspot`` entry, which Explorer stores in its
per-user Unpinned list when the user unpins it.

LanCmd starts and stops the hotspot through NetworkOperatorTetheringManager,
which uses neither entry point, so LanCmd keeps full control while both UI
entries are hidden. Every change is written to the registry and is reversible.
"""
import json
import os
from pathlib import Path
import tempfile
import threading

from local_upgrade import ordinary


PAGE = "network-mobilehotspot"
QUICK_ACTION = "Microsoft.QuickAction.MobileHotspot"
POLICY_PATH = r"Software\Microsoft\Windows\CurrentVersion\Policies\Explorer"
POLICY_NAME = "SettingsPageVisibility"
QUICK_PATH = r"Control Panel\Quick Actions\Control Center\Unpinned"

NOT_SUPPORTED = "当前 Windows 不支持隐藏移动热点入口"


def _admin():
    if os.name != "nt":
        return False
    import ctypes
    return bool(ctypes.windll.shell32.IsUserAnAdmin())


class Registry:
    """winreg adapter; tests supply an in-memory registry with the same methods."""

    def _hive(self, hive):
        import winreg
        return winreg.HKEY_LOCAL_MACHINE if hive == "machine" else winreg.HKEY_CURRENT_USER

    def read(self, hive, path, name):
        import winreg
        try:
            with winreg.OpenKey(self._hive(hive), path, 0, winreg.KEY_QUERY_VALUE) as key:
                value, kind = winreg.QueryValueEx(key, name)
            return value, "string" if kind == winreg.REG_SZ else "other"
        except FileNotFoundError:
            return None, None

    def write(self, hive, path, name, value, kind):
        import winreg
        types = {"string": winreg.REG_SZ, "none": winreg.REG_NONE}
        with winreg.CreateKeyEx(self._hive(hive), path, 0, winreg.KEY_SET_VALUE) as key:
            winreg.SetValueEx(key, name, 0, types[kind], value)

    def delete(self, hive, path, name):
        import winreg
        try:
            with winreg.OpenKey(self._hive(hive), path, 0, winreg.KEY_SET_VALUE) as key:
                winreg.DeleteValue(key, name)
        except FileNotFoundError:
            pass


def _items(text):
    return [item.strip() for item in text.split(";") if item.strip()]


def page_hidden(current):
    """Whether the Settings page is hidden by the current policy value."""
    text = current.strip() if isinstance(current, str) else ""
    lower = text.lower()
    if lower.startswith("hide:"):
        return any(item.lower() == PAGE for item in _items(lower[5:]))
    if lower.startswith("showonly:"):
        return PAGE not in {item.lower() for item in _items(lower[9:])}
    return False


def policy_value(current, enabled):
    """Return (new value or None to delete, hidden after, notice) for SettingsPageVisibility."""
    text = current.strip() if isinstance(current, str) else ""
    if not text:
        return ("hide:" + PAGE, True, "") if enabled else (None, False, "")
    lower = text.lower()
    if lower.startswith("hide:"):
        items = _items(text[5:])
        present = any(item.lower() == PAGE for item in items)
        if enabled == present:
            return current, present, ""
        if enabled:
            return "hide:" + ";".join(items + [PAGE]), True, ""
        kept = [item for item in items if item.lower() != PAGE]
        return ("hide:" + ";".join(kept), False, "") if kept else (None, False, "")
    if lower.startswith("showonly:"):
        present = PAGE in {item.lower() for item in _items(lower[9:])}
        hidden = not present
        # Editing an administrator's showonly list would change every page
        # outside the list, so the conflicting policy is reported untouched.
        notice = ("此电脑的 showonly 策略已隐藏移动热点页面，未修改现有策略" if hidden else
                  "此电脑的 showonly 策略包含移动热点页面，未修改现有策略")
        return current, hidden, notice
    raise ValueError("现有 SettingsPageVisibility 策略格式无法识别，未修改")


def describe(hidden, quick):
    if hidden and quick:
        return "系统设置页与快速设置入口均已隐藏"
    if hidden:
        return "系统设置页已隐藏，快速设置入口仍显示"
    if quick:
        return "快速设置入口已取消固定，系统设置页仍可访问"
    return "系统设置页与快速设置入口均可见"


class HotspotVisibility:
    """Persist the hidden/visible state of the two system hotspot entries."""

    def __init__(self, path, registry=None, admin=None):
        self.path = Path(path)
        self.registry = registry or Registry()
        self.admin = admin or _admin
        self.lock = threading.RLock()

    def _record(self):
        try:
            ordinary(self.path)
            with self.path.open("rb") as stream:
                data = json.loads(stream.read(257))
            return data if isinstance(data, dict) else {}
        except (FileNotFoundError, OSError, ValueError):
            return {}

    def _store(self, record):
        temp = None
        try:
            ordinary(self.path.parent, directory=True)
            with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=self.path.parent,
                    prefix=".hotspot-visibility-", suffix=".tmp", delete=False) as stream:
                temp = Path(stream.name)
                json.dump(record, stream, ensure_ascii=False)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(temp, self.path)
            temp = None
        finally:
            if temp:
                try:
                    temp.unlink()
                except OSError:
                    pass

    def _read(self):
        value, kind = self.registry.read("machine", POLICY_PATH, POLICY_NAME)
        text = value.strip() if isinstance(value, str) else ""
        if value is not None and kind != "string":
            raise ValueError("SettingsPageVisibility 不是字符串，未修改")
        if text and not text.lower().startswith(("hide:", "showonly:")):
            raise ValueError("现有 SettingsPageVisibility 策略格式无法识别，未修改")
        return text, page_hidden(text)

    def _quick(self):
        value, _ = self.registry.read("user", QUICK_PATH, QUICK_ACTION)
        return value is not None

    def status(self):
        with self.lock:
            try:
                text, hidden = self._read()
                quick = self._quick()
            except (OSError, ValueError) as exc:
                return dict(supported=False, hidden=False, quick_action_hidden=False,
                            page_value="", notice=str(exc) or NOT_SUPPORTED, message="")
            notice = ""
            if text.lower().startswith("showonly:"):
                notice = "移动热点页面由 showonly 策略控制" + ("（已隐藏）" if hidden else "（当前可见）")
            message = describe(hidden, quick)
            if hidden or quick:
                message += "；LanCmd 仍可正常开关热点"
            return dict(supported=True, hidden=hidden, quick_action_hidden=quick,
                        page_value=text, notice=notice, message=message)

    def set_hidden(self, enabled):
        if type(enabled) is not bool:
            raise ValueError("请明确选择隐藏或恢复移动热点入口")
        if not self.admin():
            raise ValueError("隐藏或恢复系统移动热点入口需要管理员接收端；未自动提权")
        with self.lock:
            current, _ = self._read()
            new, _, notice = policy_value(current, enabled)
            changed = False
            if new != current:
                if new is None:
                    self.registry.delete("machine", POLICY_PATH, POLICY_NAME)
                else:
                    self.registry.write("machine", POLICY_PATH, POLICY_NAME, new, "string")
                changed = True
            record = self._record()
            if enabled and not self._quick():
                self.registry.write("user", QUICK_PATH, QUICK_ACTION, b"", "none")
                record["quick_action"] = True
                self._store(record)
                changed = True
            elif not enabled and self._quick() and record.get("quick_action") is True:
                self.registry.delete("user", QUICK_PATH, QUICK_ACTION)
                record["quick_action"] = False
                self._store(record)
                changed = True
            text, hidden = self._read()
            quick = self._quick()
            if not enabled and quick and record.get("quick_action") is not True:
                notice = "快捷设置入口原本已取消固定，非 LanCmd 设置，未自动恢复"
            confirmed = hidden == enabled and quick == enabled
            if confirmed:
                message = ("已隐藏 Windows 移动热点入口：" + describe(hidden, quick) +
                           "；LanCmd 仍可正常开关热点。桌面与快速设置需重新登录或重启资源管理器后刷新"
                           if enabled else "已恢复 Windows 移动热点入口：" + describe(hidden, quick))
                if notice:
                    message += "。" + notice
            else:
                message = ("未能完全" + ("隐藏" if enabled else "恢复") + "移动热点入口：" +
                           describe(hidden, quick) + ("；" + notice if notice else ""))
            return dict(confirmed=confirmed, hidden=hidden, quick_action_hidden=quick,
                        page_value=text, changed=changed, notice=notice, message=message)
