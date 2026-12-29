"""Read-only Windows counters and opt-in camera alerts. Never activate a camera."""
import ctypes
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import threading
import time
from types import SimpleNamespace
import unittest
from unittest import mock

WINDOWS = Path(__file__).resolve().parents[1] / "windows"
sys.path.insert(0, str(WINDOWS))
from camera_alerts import CameraAlerts, Watch, devices
from kernel_stats import PerformanceInfo, kernel_stats, read_stats, snapshot


class KernelTests(unittest.TestCase):
    def test_page_counts_are_converted_and_large_uptime_is_preserved(self):
        info = PerformanceInfo(PhysicalTotal=4_194_304, PhysicalAvailable=123,
                               KernelPaged=234, KernelNonpaged=67, KernelTotal=301,
                               PageSize=4096, CommitLimit=8_388_608, ThreadCount=50)
        stats = snapshot(info, 9_999_999_123, (10, 0, 26100))
        self.assertEqual("10.0.26100", stats["version"])
        self.assertEqual(16 * 1024**3, stats["physical_bytes"])
        self.assertEqual(32 * 1024**3, stats["limit_bytes"])
        self.assertEqual(301 * 4096, stats["kernel_bytes"])
        self.assertEqual(9_999_999, stats["uptime_s"])
        self.assertEqual(50, stats["threads"])
        self.assertEqual(104 if ctypes.sizeof(ctypes.c_void_p) == 8 else 56, ctypes.sizeof(info))
        with self.assertRaises(ValueError):
            snapshot(PerformanceInfo(), 1, (10, 0, 0))

    def test_read_only_over_the_wire(self):
        with mock.patch("kernel_stats.read_stats", return_value={"handles": 8}) as read:
            self.assertEqual({"stats": {"handles": 8}}, kernel_stats({"cmd": "kernel_stats", "id": 1}, ValueError))
            for field in ("line", "action", "params", "shell"):
                with self.assertRaises(ValueError):
                    kernel_stats({field: "invalid"}, ValueError)
            read.assert_called_once_with()

    @unittest.skipUnless(os.name == "nt", "native Windows kernel")
    def test_native_stats(self):
        result = read_stats()
        self.assertGreater(result["processes"], 0)
        self.assertGreater(result["kernel_bytes"], 0)
        self.assertGreaterEqual(result["physical_bytes"], result["available_bytes"])


class AlertTests(unittest.TestCase):
    def setUp(self):
        self.sources = [dict(name="Camera", link="USB#A"), dict(name="Camera", link="USB#B")]
        self.alerts = CameraAlerts("LanCmdCapture.exe")
        self.alerts.inventory = lambda: devices(self.sources)
        self.phone = SimpleNamespace(client_id="same", peer="192.0.2.1")
        self.other = SimpleNamespace(client_id="same", peer="192.0.2.2")
        self.first, self.second = devices(self.sources)

    def request(self, action, state=None, **kwargs):
        return self.alerts.request(dict(action=action, **kwargs), state or self.phone, ValueError)

    def test_distinct_stable_ids_and_no_symbolic_link_in_list(self):
        items = self.request("list")["items"]
        self.assertNotIn("USB#", json.dumps(items))
        self.assertNotEqual(items[0]["device_id"], items[1]["device_id"])
        self.sources.reverse()
        self.sources[0]["link"] = "usb#b"
        self.assertEqual(self.second, self.request("list")["items"][0]["device_id"])
        self.assertEqual({}, devices([dict(link=""), dict(link="x\ny")]))
        with self.assertRaises(ValueError):
            devices({"error": "unavailable"})

    def test_missing_device_and_untrusted_options_never_spawn(self):
        self.sources.pop()
        with mock.patch("camera_alerts.subprocess.Popen") as launch:
            for params in (dict(device_id=self.second), dict(device_id="USB#A"),
                           dict(device_id=self.first, peer="wrong"), dict(device_id=self.first, approve=True)):
                with self.assertRaises(ValueError):
                    self.request("start", **params)
            launch.assert_not_called()
            self.assertIsNone(getattr(self.phone, "camera_watch", None))

    def test_consent_gate_deduplication_and_very_short_accesses(self):
        watch = Watch(self.first)
        watch.update("active")
        self.assertEqual(0, watch.status()["sequence"])
        self.assertFalse(watch.status()["active"])
        watch.update("ready")
        self.assertTrue(watch.status()["active"])
        for event in ("active", "active", "idle", "idle", "active", "idle"):
            watch.update(event)
        self.assertEqual(2, watch.status()["sequence"])
        self.assertFalse(watch.status()["active"])
        watch.close()
        watch.update("active")
        self.assertEqual("stopped", watch.status()["status"])
        self.assertEqual(0, watch.status()["sequence"])

    def test_same_client_id_on_other_connection_has_no_access(self):
        watch = self.phone.camera_watch = Watch(self.first)
        watch.child = mock.Mock(stdin=io.BytesIO())
        pipe = watch.child.stdin
        watch.update("ready")
        watch.update("active")
        self.assertEqual({"status": "stopped"}, self.request("status", self.other))
        self.request("stop", self.other)
        self.assertEqual(1, self.request("status")["sequence"])
        self.assertFalse(pipe.closed)
        self.alerts.close(self.phone)
        self.assertTrue(pipe.closed)
        self.assertEqual({"status": "stopped"}, self.request("status"))

    def test_helper_uses_selected_link_and_real_peer_then_fails_closed_on_eof(self):
        launched, release = threading.Event(), threading.Event()

        def lines():
            yield b"ready\n"
            yield b"active\n"
            launched.set()
            release.wait(3)

        child = mock.MagicMock()
        child.__enter__.return_value = child
        child.stdin = io.BytesIO()
        child.stdout = lines()
        self.sources.reverse()
        with mock.patch("subprocess.CREATE_NO_WINDOW", 0, create=True), \
                mock.patch("camera_alerts.subprocess.Popen", return_value=child) as launch:
            try:
                self.request("start", device_id=self.first)
                self.assertTrue(launched.wait(2))
                self.assertEqual(["LanCmdCapture.exe", "watch", self.phone.peer, self.first[:8]], launch.call_args.args[0])
                self.assertEqual(b"USB#A", child.stdin.getvalue().splitlines()[0])
                self.assertEqual(1, self.request("status")["sequence"])
            finally:
                release.set()
                for _ in range(60):
                    if self.request("status")["status"] == "error":
                        break
                    time.sleep(0.05)
            self.assertEqual("error", self.request("status")["status"])
            self.assertTrue(child.stdin.closed)
            again = self.request("start", device_id=self.first)
            self.assertIn(again["status"], ("pending", "watching", "error"))

    def test_two_connections_watch_two_cameras_at_the_same_time(self):
        self.sources.reverse()
        release = threading.Event()

        def lines():
            yield b"ready\n"
            yield b"active\n"
            release.wait(3)

        def child_for(link):
            child = mock.MagicMock()
            child.__enter__.return_value = child
            child.stdin = io.BytesIO()
            child.stdout = lines()
            return child

        launches = []

        def popen(argv, **kwargs):
            launches.append((argv, kwargs))
            return child_for(argv)

        with mock.patch("subprocess.CREATE_NO_WINDOW", 0, create=True), \
                mock.patch("camera_alerts.subprocess.Popen", side_effect=popen):
            self.alerts.request(dict(action="start", device_id=self.first), self.phone, ValueError)
            self.alerts.request(dict(action="start", device_id=self.second), self.other, ValueError)
            for _ in range(60):
                if (self.alerts.request(dict(action="status"), self.phone, ValueError)["status"] == "watching"
                        and self.alerts.request(dict(action="status"), self.other, ValueError)["status"] == "watching"):
                    break
                time.sleep(0.05)
            self.assertEqual(2, len(launches))
            self.assertEqual(self.first[:8], launches[0][0][3])
            self.assertEqual(self.second[:8], launches[1][0][3])
            self.assertEqual("watching", self.alerts.request(dict(action="status"), self.phone, ValueError)["status"])
            self.assertEqual("watching", self.alerts.request(dict(action="status"), self.other, ValueError)["status"])
            self.assertEqual(1, self.alerts.request(dict(action="status"), self.phone, ValueError)["sequence"])
            self.assertEqual(1, self.alerts.request(dict(action="status"), self.other, ValueError)["sequence"])
            with self.assertRaises(ValueError):
                self.alerts.request(dict(action="start", device_id=self.second), self.phone, ValueError)
            release.set()
            self.alerts.close(self.phone)
            self.alerts.close(self.other)

    def test_declined_or_unsupported_watch_never_becomes_active(self):
        for reason in ("denied", "missing", "unsupported", "error"):
            watch = Watch(self.first)
            for event in (reason, "ready", "active", "error"):
                watch.update(event)
            self.assertEqual(reason, watch.status()["status"])
            self.assertEqual(0, watch.status()["sequence"])

    def test_stalled_helper_is_released_only_once_on_disconnect(self):
        watch = Watch(self.first)
        child = watch.child = mock.Mock(stdin=io.BytesIO())
        child.wait.side_effect = subprocess.TimeoutExpired("watch", 2)
        watch.close()
        watch.close()
        self.assertTrue(child.stdin.closed)
        child.kill.assert_called_once_with()
        self.assertEqual("stopped", watch.status()["status"])

    @unittest.skipUnless(os.name == "nt" and (WINDOWS / "LanCmdCapture.exe").exists(), "native Media Foundation")
    def test_native_enumeration_does_not_require_a_camera(self):
        response = subprocess.run([str(WINDOWS / "LanCmdCapture.exe"), "watch-list"],
                                  capture_output=True, timeout=15, check=True)
        self.assertIsInstance(json.loads(response.stdout), list)


if __name__ == "__main__":
    unittest.main()
