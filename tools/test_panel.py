"""Native panel regression; elevation approval is simulated, never automated."""
import ctypes
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


@unittest.skipUnless(os.name == "nt", "Native Windows panel helpers")
class PanelTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        path = Path(__file__).resolve().parents[1] / "windows/build-win/StartPanelTest.dll"
        if not path.is_file():
            raise RuntimeError("Build StartPanelTest.dll before running this test")
        cls.panel = ctypes.CDLL(str(path), use_last_error=True)
        cls.panel.panel_elevated.argtypes = [ctypes.c_int]
        cls.panel.panel_stop.argtypes = [ctypes.c_int]
        cls.panel.panel_tail.argtypes = [ctypes.c_wchar_p]
        cls.panel.panel_tail.restype = None
        cls.panel.panel_fingerprint.argtypes = [ctypes.c_wchar_p]
        cls.panel.panel_key_dir.argtypes = [ctypes.c_wchar_p]
        cls.panel.panel_appdata.argtypes = [ctypes.c_wchar_p]
        cls.panel.panel_request_admin.argtypes = [ctypes.c_int]

    def setUp(self):
        self.previous = os.environ.get("APPDATA", "")
        self.directory = tempfile.TemporaryDirectory(prefix="LanCmd panel 中文 ")
        self.addCleanup(self.directory.cleanup)
        self.panel.panel_appdata(self.directory.name)
        self.addCleanup(self.panel.panel_appdata, self.previous)
        self.pidfile = Path(self.directory.name) / "LanCmd/agent.pid"
        self.pidfile.parent.mkdir()

    def child(self):
        # A real receiver writes its PID only after the interpreter has started.
        # Wait for the same ordering before comparing NTFS and process times.
        child = subprocess.Popen(
            [sys.executable, "-c", "import time; print('ready', flush=True); time.sleep(60)"],
            stdout=subprocess.PIPE,
        )
        def cleanup():
            if child.poll() is None:
                child.terminate()
            child.wait(timeout=10)
        self.addCleanup(cleanup)
        with child.stdout:
            self.assertEqual(b"ready", child.stdout.readline().strip())
        return child

    def test_key_directory_and_full_fingerprint_match_the_phone(self):
        from pairing_fixture import device_tls

        folder = self.pidfile.parent
        output = ctypes.create_unicode_buffer(260)
        self.assertEqual(1, self.panel.panel_key_dir(output))
        self.assertEqual(device_tls.key_dir(folder), Path(output.value))
        self.assertTrue(Path(output.value).is_dir())
        self.assertEqual(0, self.panel.panel_fingerprint(output))
        pin = device_tls.host_identity(folder)
        path = folder / "host.sha256"
        path.write_text(pin, encoding="ascii")
        self.assertEqual(1, self.panel.panel_fingerprint(output))
        self.assertEqual([" ".join(pin[i:i+4] for i in range(row, row+16, 4))
                          for row in range(0, 64, 16)], output.value.splitlines())
        path.write_text(pin[:-1], encoding="ascii")
        self.assertEqual(0, self.panel.panel_fingerprint(output))

    def test_receiver_token_matches_current_windows_token(self):
        expected = int(bool(ctypes.windll.shell32.IsUserAnAdmin()))
        self.assertEqual(expected, self.panel.panel_elevated(os.getpid()))
        self.assertEqual(-1, self.panel.panel_elevated(0x7fffffff))

    def test_successful_stop_waits_for_exit_and_removes_its_pid_file(self):
        child = self.child()
        self.pidfile.write_text(str(child.pid))
        self.assertEqual(child.pid, self.panel.panel_running())
        self.assertEqual(1, self.panel.panel_stop(child.pid), ctypes.get_last_error())
        child.wait(timeout=2)
        self.assertFalse(self.pidfile.exists())

    def test_reused_pid_neither_blocks_start_nor_stops_a_different_process(self):
        child = self.child()
        self.pidfile.write_text(str(child.pid))
        os.utime(self.pidfile, (1_600_000_000, 1_600_000_000))
        self.assertEqual(0, self.panel.panel_running())
        self.assertEqual(0, self.panel.panel_stop(child.pid))
        self.assertIsNone(child.poll())

    def test_start_error_displays_the_end_of_a_long_log(self):
        path = self.pidfile.with_name("launcher.log")
        path.write_text("old log" + "x" * 5000 + "最新错误", encoding="utf-8")
        tail = ctypes.create_unicode_buffer(1600)
        self.panel.panel_tail(tail)
        self.assertTrue(tail.value.endswith("最新错误"))
        self.assertNotIn("old log", tail.value)

    def test_failed_stop_preserves_running_state_file(self):
        self.pidfile.write_text(str(os.getpid()))
        self.assertEqual(0, self.panel.panel_stop(os.getpid()))
        self.assertEqual(str(os.getpid()), self.pidfile.read_text())

    def test_stopping_old_pid_does_not_remove_replacement_state_file(self):
        child = self.child()
        self.pidfile.write_text("1234567")
        self.assertEqual(1, self.panel.panel_stop(child.pid), ctypes.get_last_error())
        self.assertEqual("1234567", self.pidfile.read_text())

    def test_uac_cancel_and_approval_leave_old_receiver_until_replacement_starts(self):
        child = self.child()
        self.pidfile.write_text(str(child.pid))
        # Both cases use a fake ShellExecuteEx: no actual elevation dialog opens.
        for profile in (self.directory.name, self.directory.name + "\\"):
            self.panel.panel_appdata(profile)
            for approved in (0, 1):
                self.assertEqual(1, self.panel.panel_request_admin(approved))
                self.assertIsNone(child.poll())
                self.assertEqual(str(child.pid), self.pidfile.read_text())


if __name__ == "__main__":
    unittest.main()
