"""Start the real entry point with the module isolation used by portable Python."""
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import time
import unittest

from pairing_fixture import seed


ROOT = Path(__file__).resolve().parents[1]


class IsolatedStartupTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="lancmd-isolated-")
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.env = dict(os.environ, APPDATA=str(self.root), XDG_CONFIG_HOME=str(self.root))
        # -I ignores PYTHONUTF8; mirror the native launcher's UTF-8 setting
        # explicitly so redirected Chinese status output works on English Windows.
        self.command = [sys.executable, "-I", "-X", "utf8", str(ROOT / "windows/lan_command_agent.py")]

    def test_status_imports_all_features_without_script_directory_on_python_path(self):
        result = subprocess.run(self.command + ["--status"], cwd=self.root, env=self.env,
                                capture_output=True, timeout=20)
        output = result.stdout.decode("utf-8", "replace")
        self.assertEqual(1, result.returncode, result.stderr.decode("utf-8", "replace"))
        self.assertIn("LanCmd Agent v", output)
        self.assertNotIn(b"Traceback", result.stderr)

    def test_controller_without_arguments_prints_help_instead_of_starting(self):
        result = subprocess.run(self.command, cwd=self.root, env=dict(self.env, LANCMD_LAUNCHER="LanCmdCtl"),
                                capture_output=True, timeout=15)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn(b"--status", result.stdout)
        self.assertFalse(list(self.root.rglob("agent.pid")))

    @unittest.skipUnless(os.name == "nt", "Windows process creation time")
    def test_status_rejects_reused_pid_and_stop_leaves_new_process_alone(self):
        config = self.root / "LanCmd"
        config.mkdir()
        pidfile = config / "agent.pid"
        child = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(60)"])
        try:
            pidfile.write_text(str(child.pid))
            os.utime(pidfile, (1_600_000_000, 1_600_000_000))
            for command in ("--status", "--stop"):
                result = subprocess.run(self.command + [command], cwd=self.root, env=self.env,
                                        capture_output=True, timeout=15)
                self.assertEqual(1, result.returncode, result.stderr)
                self.assertNotIn(b"Traceback", result.stderr)
                self.assertIsNone(child.poll())
        finally:
            child.terminate()
            child.wait(10)

    def test_receiver_starts_and_serves_with_isolated_python(self):
        with socket.socket() as reservation:
            reservation.bind(("127.0.0.1", 0))
            port = reservation.getsockname()[1]
        config = self.root / ("LanCmd" if os.name == "nt" else "lancmd")
        config.mkdir()
        (config / "agent.json").write_text(json.dumps(dict(bind="127.0.0.1", port=port,
                                                          discovery_port=0)), encoding="utf-8")
        context = seed(config)
        invitation = config / "pairing.code"
        invitation.write_bytes(b"stale")
        pairs = config / "paired.json"
        legacy = "6" * 32
        pairs.write_text(json.dumps({"saved-phone": dict(token=legacy)}), encoding="utf-8")
        original = pairs.read_bytes()
        with (self.root / "output.log").open("wb") as output:
            process = subprocess.Popen(self.command, cwd=ROOT.parent, env=self.env,
                                       stdin=subprocess.DEVNULL, stdout=output, stderr=output)
            try:
                deadline = time.monotonic() + 20
                while True:
                    self.assertIsNone(process.poll(), (self.root / "output.log").read_text(errors="replace"))
                    try:
                        connection = socket.create_connection(("127.0.0.1", port), timeout=1)
                        break
                    except OSError:
                        if time.monotonic() >= deadline:
                            self.fail("Isolated receiver did not listen: " +
                                      (self.root / "output.log").read_text(errors="replace"))
                        time.sleep(.1)
                self.assertFalse(invitation.exists())
                self.assertEqual((config / "pin.txt").read_text(), (config / "host.sha256").read_text())
                connection.settimeout(10)
                with context.wrap_socket(connection) as secure, secure.makefile("rwb") as stream:
                    def call(cmd, **fields):
                        stream.write(json.dumps(dict(id=1, cmd=cmd, **fields)).encode() + b"\n")
                        stream.flush()
                        return json.loads(stream.readline())
                    self.assertEqual(401, call("capabilities")["ecode"])
                    self.assertEqual(426, call("hello", client_id="isolated-startup")["ecode"])
                    self.assertEqual(401, call("ping")["ecode"])
                    self.assertEqual(3, call("hello", pairing=3)["pairing"])
                    capabilities = call("capabilities")
                    self.assertTrue(capabilities["ok"])
                    self.assertIn("storage", capabilities["features"])
                    self.assertEqual("stopped", call("camera_alerts", action="status")["status"])
                    self.assertFalse(call("camera_alerts", action="start", device_id="unknown")["ok"])
                    self.assertFalse(call("kernel_stats", action="change")["ok"])
                    self.assertEqual(os.name == "nt", call("kernel_stats")["ok"])
                    existing = call("hello", client_id="saved-phone", token=legacy)
                    self.assertEqual(426, existing["ecode"])
                    self.assertEqual(401, call("ping")["ecode"])
                    self.assertTrue(call("hello", pairing=3)["ok"])
                    self.assertTrue(call("ping")["ok"])
                    self.assertEqual(original, pairs.read_bytes())
            finally:
                if process.poll() is None:
                    process.terminate()
                process.wait(10)


if __name__ == "__main__":
    unittest.main()
