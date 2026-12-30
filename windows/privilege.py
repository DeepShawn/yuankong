"""Higher-privilege acquisition for force-stop operations.

The receiver normally runs as the logged-in user. High-risk actions (forcing a
USB storage disconnect, disabling cameras/microphones, ending SYSTEM processes)
need an elevated receiver. Windows requires a UAC consent on the computer for
that, so the phone can only trigger the existing Start.exe elevation flow.
"""
import ctypes
import os
import subprocess
import threading

SID_SYSTEM = "S-1-5-18"


def is_system():
    """True when the current process token is the local SYSTEM account."""
    if os.name != "nt":
        return False
    try:
        out = subprocess.run(["whoami", "/user"], capture_output=True, timeout=8,
                             creationflags=0x08000000).stdout.decode("utf-8", "replace")
    except Exception:
        return False
    return SID_SYSTEM in out


def enable_debug_privilege():
    """Enable SeDebugPrivilege so an administrator receiver can open and end
    more SYSTEM-owned processes. Returns True when the privilege is enabled."""
    if os.name != "nt":
        return False
    try:
        from ctypes import wintypes as w
        advapi32 = ctypes.WinDLL("advapi32", use_last_error=True)
        kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
        kernel32.GetCurrentProcess.restype = w.HANDLE
        token = w.HANDLE()
        if not advapi32.OpenProcessToken(kernel32.GetCurrentProcess(), 0x0008 | 0x0020,
                                         ctypes.byref(token)):
            return False

        class LUID(ctypes.Structure):
            _fields_ = [("LowPart", w.DWORD), ("HighPart", ctypes.c_long)]

        class LUID_AND_ATTRIBUTES(ctypes.Structure):
            _fields_ = [("Luid", LUID), ("Attributes", w.DWORD)]

        class TOKEN_PRIVILEGES(ctypes.Structure):
            _fields_ = [("PrivilegeCount", w.DWORD),
                        ("Privileges", LUID_AND_ATTRIBUTES * 1)]

        try:
            luid = LUID()
            advapi32.LookupPrivilegeValueW.argtypes = [w.LPCWSTR, w.LPCWSTR, ctypes.POINTER(LUID)]
            if not advapi32.LookupPrivilegeValueW(None, "SeDebugPrivilege", ctypes.byref(luid)):
                return False
            tp = TOKEN_PRIVILEGES()
            tp.PrivilegeCount = 1
            tp.Privileges[0].Luid = luid
            tp.Privileges[0].Attributes = 0x00000002  # SE_PRIVILEGE_ENABLED
            advapi32.AdjustTokenPrivileges.argtypes = [w.HANDLE, w.BOOL,
                                                       ctypes.POINTER(TOKEN_PRIVILEGES),
                                                       w.DWORD, ctypes.c_void_p, ctypes.POINTER(w.DWORD)]
            if not advapi32.AdjustTokenPrivileges(token, False, ctypes.byref(tp),
                                                  0, None, None):
                return False
            return ctypes.get_last_error() == 0
        finally:
            kernel32.CloseHandle(token)
    except Exception:
        return False


def shell_runas(program, parameters, directory):
    """Start a program with the UAC 'run as administrator' verb."""
    if os.name != "nt":
        return 0
    try:
        shell32 = ctypes.WinDLL("shell32", use_last_error=True)
        shell32.ShellExecuteW.restype = ctypes.c_void_p
        shell32.ShellExecuteW.argtypes = [ctypes.c_void_p, ctypes.c_wchar_p, ctypes.c_wchar_p,
                                          ctypes.c_wchar_p, ctypes.c_wchar_p, ctypes.c_int]
        return int(shell32.ShellExecuteW(None, "runas", program, parameters, directory, 1) or 0)
    except Exception:
        return 0


class Privilege:
    def __init__(self, admin, program_dir, app_dir, shell=None, system=None, debug=None):
        self.admin = admin
        self.program_dir = program_dir
        self.app_dir = app_dir
        self.shell = shell or shell_runas
        self.system = system or is_system
        self.debug = debug or enable_debug_privilege
        self._debug_on = False
        self.lock = threading.Lock()

    def status(self):
        admin = bool(self.admin())
        debug = False
        if admin:
            with self.lock:
                if not self._debug_on:
                    self._debug_on = bool(self.debug())
                debug = self._debug_on
        return {
            "admin": admin,
            "system": bool(self.system()) if admin else False,
            "debug": debug,
            "start_exists": os.path.isfile(os.path.join(self.program_dir, "Start.exe")),
        }

    def request(self, q, error):
        action = q.get("action", "status")
        if set(q) - {"cmd", "id", "action"}:
            raise error("权限参数无效")
        if action == "status":
            return self.status()
        if action != "elevate":
            raise error("未知权限操作")
        if os.name != "nt":
            raise error("仅支持 Windows")
        if self.admin():
            return {"admin": True, "requested": False,
                    "message": "接收端已是管理员权限，无需再次授权"}
        start = os.path.join(self.program_dir, "Start.exe")
        if not os.path.isfile(start):
            raise error("找不到 Start.exe，请使用完整接收端目录并更新到新版")
        appdata = os.environ.get("APPDATA") or self.app_dir
        params = '--restart-admin --profile-appdata "%s"' % appdata
        rc = self.shell(start, params, self.program_dir)
        if rc <= 32:
            raise error("无法打开管理员授权（错误 %d）。请在电脑打开 Start.exe 点击「管理员启动 / 重启」" % rc)
        return {"admin": False, "requested": True,
                "message": "已在电脑弹出管理员授权（UAC）。请在电脑上点「是」；批准后接收端会以管理员重启，手机会短暂断开并自动重连。"}
