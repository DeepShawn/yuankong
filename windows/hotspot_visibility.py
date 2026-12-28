"""Hide the Windows mobile hotspot entry points without disabling the hotspot.

The Settings app page ``network-mobilehotspot`` follows the documented
SettingsPageVisibility policy. The Quick Settings toggle is the user's
``Microsoft.QuickAction.MobileHotspot`` entry, stored in the per-user Unpinned
list, and Windows 11 22H2+ also honours the SimplifyQuickSettings policy, which
reduces Quick Settings to Wi-Fi, Bluetooth, Accessibility and VPN buttons.

LanCmd starts and stops the hotspot through NetworkOperatorTetheringManager,
which uses none of those entry points, so LanCmd keeps full control while the
UI entries are hidden. Every change is written to the registry and is reversible.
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
PINNED_PATH = r"Control Panel\Quick Actions\Pinned"
SIMPLIFY_PATH = r"Software\Policies\Microsoft\Windows\Explorer"
SIMPLIFY_NAME = "SimplifyQuickSettings"
WINDOWS_11 = 22000
WINDOWS_11_22H2 = 22621

# The 20 quick actions Windows 10 21H2/22H2 ships with, as stored under
# Control Panel\Quick Actions\Pinned. The tethering entry is the mobile hotspot.
WINDOWS_10_DEFAULT_PINS = (
    ("0", "SystemSettings_ShellMode_Toggle"),
    ("1", "QuickActions_Launcher_AvailableNetworks"),
    ("2", "SystemSettings_Launcher_QuickNote"),
    ("3", "QuickActions_Launcher_AllSettings"),
    ("4", "SystemSettings_Radio_IsAirplaneModeEnabled"),
    ("5", "SystemSettings_Privacy_LocationEnabledUser"),
    ("6", "SystemSettings_Notifications_DoNotDisturb_Toggle"),
    ("7", "SystemSettings_Display_Brightness"),
    ("8", "SystemSettings_Device_BluetoothQuickAction"),
    ("9", "SystemSettings_Connections_Add_VPN"),
    ("10", "SystemSettings_BatterySaver_LandingPage_OverrideControl"),
    ("11", "QuickActions_Launcher_DisplayTopology"),
    ("12", "QuickActions_Launcher_DeviceDiscovery"),
    ("13", "QuickActions_Launcher_DeviceControl"),
    ("14", "SystemSettings_Display_IsRotationLockedQuickAction"),
    ("15", "SystemSettings_Display_QuickAction_ColorProfile"),
    ("16", "SystemSettings_Network_MB_QuickAction"),
    ("17", "SystemSettings_Network_Tethering_QuickAction"),
    ("18", "SystemSettings_Display_BlueLight_ManualToggleQuickAction"),
    ("19", "QuickActions_Launcher_ScreenClipping"),
)
HOTSPOT_PINS = ("tethering", "hotspot")

NOT_SUPPORTED = "当前 Windows 不支持隐藏移动热点入口"


def _build():
    if os.name != "nt":
        return 0
    import sys
    return getattr(sys.getwindowsversion(), "build", 0)


def _admin():
    if os.name != "nt":
        return False
    import ctypes
    return bool(ctypes.windll.shell32.IsUserAnAdmin())


def _refresh_explorer():
    # Quick action edits are read when Explorer starts; restart the shell so the
    # change applies without signing out. Returns False outside Windows.
    if os.name != "nt":
        return False
    import subprocess
    try:
        subprocess.run(["taskkill", "/f", "/im", "explorer.exe"], capture_output=True,
                       creationflags=subprocess.CREATE_NO_WINDOW, timeout=15)
        subprocess.Popen(["explorer.exe"], creationflags=subprocess.CREATE_NO_WINDOW)
        return True
    except (OSError, subprocess.SubprocessError):
        return False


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
            named = "string" if kind == winreg.REG_SZ else "dword" if kind == winreg.REG_DWORD else "other"
            return value, named
        except FileNotFoundError:
            return None, None

    def exists(self, hive, path, name):
        # QueryValueEx returns None for an existing REG_NONE value with no data,
        # which is exactly how Explorer stores an unpinned Quick Settings item.
        import winreg
        try:
            with winreg.OpenKey(self._hive(hive), path, 0, winreg.KEY_QUERY_VALUE) as key:
                winreg.QueryValueEx(key, name)
            return True
        except FileNotFoundError:
            return False

    def write(self, hive, path, name, value, kind):
        import winreg
        types = {"string": winreg.REG_SZ, "dword": winreg.REG_DWORD, "none": winreg.REG_NONE}
        with winreg.CreateKeyEx(self._hive(hive), path, 0, winreg.KEY_SET_VALUE) as key:
            winreg.SetValueEx(key, name, 0, types[kind], value)

    def values(self, hive, path):
        import winreg
        try:
            with winreg.OpenKey(self._hive(hive), path, 0, winreg.KEY_QUERY_VALUE) as key:
                items = []
                index = 0
                while True:
                    try:
                        name, value, kind = winreg.EnumValue(key, index)
                    except OSError:
                        break
                    named = "string" if kind == winreg.REG_SZ else "dword" if kind == winreg.REG_DWORD else "other"
                    items.append((name, value, named))
                    index += 1
                return items
        except FileNotFoundError:
            return None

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
        return ("Hide:" + PAGE, True, "") if enabled else (None, False, "")
    lower = text.lower()
    if lower.startswith("hide:"):
        items = _items(text[5:])
        present = any(item.lower() == PAGE for item in items)
        if enabled == present:
            return current, present, ""
        if enabled:
            return "Hide:" + ";".join(items + [PAGE]), True, ""
        kept = [item for item in items if item.lower() != PAGE]
        return ("Hide:" + ";".join(kept), False, "") if kept else (None, False, "")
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
        return "快速设置入口已隐藏，系统设置页仍可访问"
    return "系统设置页与快速设置入口均可见"


class HotspotVisibility:
    """Persist the hidden/visible state of the two system hotspot entries."""

    def __init__(self, path, registry=None, admin=None, build=None):
        self.path = Path(path)
        self.registry = registry or Registry()
        self.admin = admin or _admin
        self.build = build or _build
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

    def _policy(self, scope):
        value, kind = self.registry.read(scope, POLICY_PATH, POLICY_NAME)
        text = value.strip() if isinstance(value, str) else ""
        if value is not None and kind != "string":
            raise ValueError("SettingsPageVisibility 不是字符串，未修改")
        if text and not text.lower().startswith(("hide:", "showonly:")):
            raise ValueError("现有 SettingsPageVisibility 策略格式无法识别，未修改")
        return text, page_hidden(text)

    def _read(self):
        machine, machine_hidden = self._policy("machine")
        user, user_hidden = self._policy("user")
        text = machine or user
        return text, machine_hidden or user_hidden, {"machine": (machine, machine_hidden), "user": (user, user_hidden)}

    def _quick(self):
        return self.registry.exists("user", QUICK_PATH, QUICK_ACTION)

    def _pinned_items(self):
        """All Pinned values, or None when the key cannot be read."""
        items = self.registry.values("user", PINNED_PATH)
        if items is None:
            return None
        return [(name, value) for name, value, kind in items if kind == "string"]

    def _pinned(self):
        items = self._pinned_items()
        if items is None:
            return None
        return [(name, value) for name, value in items
                if value.lower().find(HOTSPOT_PINS[0]) >= 0 or value.lower().find(HOTSPOT_PINS[1]) >= 0]

    def _quick_state(self):
        """Return (hidden, unpinned, simplified, pinned-hotspot-list)."""
        unpinned = self._quick()
        simplified = self._simplified()
        pinned_all = self._pinned_items()
        pinned = self._pinned()
        if self.build() >= WINDOWS_11:
            hidden = unpinned or simplified
        elif pinned_all is None:
            hidden = unpinned
        else:
            # Windows 10 with an empty Pinned list still shows its defaults.
            hidden = pinned_all != [] and not pinned
        return hidden, unpinned, simplified, pinned

    def _simplified(self):
        value, kind = self.registry.read("machine", SIMPLIFY_PATH, SIMPLIFY_NAME)
        return kind == "dword" and value == 1

    def _supports_simplify(self):
        return self.build() >= WINDOWS_11_22H2

    def _heal(self, hidden):
        # Upgrades from 4.5.0/4.5.1 only wrote the Unpinned record. Finish a hide
        # that LanCmd owns: Windows 10 also displays entries from the Pinned list.
        if not hidden:
            return
        record = self._record()
        if record.get("quick_action") is not True:
            return
        changed = False
        pinned = self._pinned()
        if pinned:
            for name, value in pinned:
                try:
                    self.registry.delete("user", PINNED_PATH, name)
                    changed = True
                except OSError:
                    pass
            if changed:
                record["pinned"] = [list(item) for item in pinned]
        elif self._pinned_items() == [] and not record.get("pinned_defaults") and self.build() < WINDOWS_11:
            for name, value in WINDOWS_10_DEFAULT_PINS:
                if any(token in value.lower() for token in HOTSPOT_PINS):
                    continue
                try:
                    self.registry.write("user", PINNED_PATH, name, value, "string")
                    changed = True
                except OSError:
                    pass
            record["pinned_defaults"] = True
        if self._supports_simplify() and not self._simplified():
            try:
                self.registry.write("machine", SIMPLIFY_PATH, SIMPLIFY_NAME, 1, "dword")
                record["simplify"] = True
                changed = True
            except OSError:
                pass
        if changed:
            try:
                self._store(record)
            except OSError:
                pass

    def _normalize(self, scopes):
        # 4.5.0/4.5.1 wrote only HKLM with a lowercase prefix. Once a hide is on,
        # make sure both policy scopes use the documented Hide: string.
        for scope in ("machine", "user"):
            current, hidden = scopes[scope]
            if hidden:
                target = ("Hide:" + current[5:]) if current.lower().startswith("hide:") else current
            else:
                target, _, _ = policy_value(current, True)
            if target != current:
                try:
                    self.registry.write(scope, POLICY_PATH, POLICY_NAME, target, "string")
                except OSError:
                    pass

    def status(self):
        with self.lock:
            try:
                text, hidden, scopes = self._read()
                if hidden:
                    self._normalize(scopes)
                    text, hidden, scopes = self._read()
                self._heal(hidden)
                hidden_quick, quick, simplified, pinned = self._quick_state()
            except (OSError, ValueError) as exc:
                return dict(supported=False, hidden=False, quick_action_hidden=False,
                            quick_action_unpinned=False, quick_settings_simplified=False,
                            page_value="", notice=str(exc) or NOT_SUPPORTED, message="")
            notice = ""
            if any(value.lower().startswith("showonly:") for value, _ in scopes.values()):
                notice = "移动热点页面由 showonly 策略控制" + ("（已隐藏）" if hidden else "（当前可见）")
            message = describe(hidden, hidden_quick)
            if simplified:
                message += "（快速设置已简化）"
            if hidden or hidden_quick:
                message += "；LanCmd 仍可正常开关热点"
            return dict(supported=True, hidden=hidden, quick_action_hidden=hidden_quick,
                        quick_action_unpinned=quick, quick_settings_simplified=simplified,
                        page_value=text, notice=notice, message=message)

    def set_hidden(self, enabled):
        if type(enabled) is not bool:
            raise ValueError("请明确选择隐藏或恢复移动热点入口")
        if not self.admin():
            raise ValueError("隐藏或恢复系统移动热点入口需要管理员接收端；未自动提权")
        with self.lock:
            _, _, scopes = self._read()
            changed = False
            notice = ""
            for scope in ("machine", "user"):
                current, _ = scopes[scope]
                new, _, warning = policy_value(current, enabled)
                if warning:
                    notice = warning
                if new != current:
                    if new is None:
                        self.registry.delete(scope, POLICY_PATH, POLICY_NAME)
                    else:
                        self.registry.write(scope, POLICY_PATH, POLICY_NAME, new, "string")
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
            pinned = self._pinned()
            if enabled and pinned:
                for name, value in pinned:
                    self.registry.delete("user", PINNED_PATH, name)
                record["pinned"] = [list(item) for item in pinned]
                self._store(record)
                changed = True
            elif enabled and self._pinned_items() == [] and self.build() < WINDOWS_11 \
                    and not record.get("pinned_defaults"):
                for name, value in WINDOWS_10_DEFAULT_PINS:
                    if any(token in value.lower() for token in HOTSPOT_PINS):
                        continue
                    self.registry.write("user", PINNED_PATH, name, value, "string")
                record["pinned_defaults"] = True
                self._store(record)
                changed = True
            elif not enabled and record.get("pinned"):
                for name, value in record.get("pinned", []):
                    self.registry.write("user", PINNED_PATH, name, value, "string")
                record["pinned"] = []
                self._store(record)
                changed = True
            elif not enabled and record.get("pinned_defaults"):
                for name, value in WINDOWS_10_DEFAULT_PINS:
                    if any(token in value.lower() for token in HOTSPOT_PINS):
                        continue
                    self.registry.delete("user", PINNED_PATH, name)
                record["pinned_defaults"] = False
                self._store(record)
                changed = True
            if enabled and self._supports_simplify() and not self._simplified():
                self.registry.write("machine", SIMPLIFY_PATH, SIMPLIFY_NAME, 1, "dword")
                record["simplify"] = True
                self._store(record)
                changed = True
            elif not enabled and self._simplified() and record.get("simplify") is True:
                self.registry.delete("machine", SIMPLIFY_PATH, SIMPLIFY_NAME)
                record["simplify"] = False
                self._store(record)
                changed = True
            text, hidden, _ = self._read()
            quick, unpinned, simplified, pinned = self._quick_state()
            if not enabled and quick:
                if unpinned and record.get("quick_action") is not True:
                    notice = "快捷设置入口原本已隐藏（非 LanCmd 设置），未自动恢复"
                if simplified and record.get("simplify") is not True:
                    notice = "快速设置已由其他策略简化，未自动恢复"
            extra = ""
            if enabled and simplified and record.get("simplify") is True:
                extra = "已同时启用 Windows 简化快速设置（快速设置只保留 Wi-Fi、蓝牙、辅助功能和 VPN 按钮）"
            if changed and _refresh_explorer():
                extra = (extra + "；" if extra else "") + "已重启资源管理器刷新快速操作"
            confirmed = hidden == enabled and quick == enabled
            if confirmed:
                message = ("已隐藏 Windows 移动热点入口：" + describe(hidden, quick) +
                           "；LanCmd 仍可正常开关热点。桌面与快速设置需重新登录或重启资源管理器后刷新"
                           if enabled else "已恢复 Windows 移动热点入口：" + describe(hidden, quick))
                for note in (extra, notice):
                    if note:
                        message += "。" + note
            else:
                message = ("未能完全" + ("隐藏" if enabled else "恢复") + "移动热点入口：" +
                           describe(hidden, quick) + ("；" + notice if notice else ""))
            return dict(confirmed=confirmed, hidden=hidden, quick_action_hidden=quick,
                        quick_action_unpinned=unpinned, quick_settings_simplified=simplified,
                        pinned_hotspot=bool(pinned), page_value=text, changed=changed,
                        notice=notice, message=message)
