"""App-freeze recovery lock: stale failure must not block upgrade forever."""
import sys
import unittest
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'windows'))
from app_freeze import AppFreeze


class FreezeRecoveryTests(unittest.TestCase):
    def setUp(self):
        self.app = AppFreeze()
        self.addCleanup(self.app.close)
        self.state = SimpleNamespace(client_id="phone")

    def test_stale_failure_can_be_cleared_and_does_not_block_upgrade(self):
        message = "冻结恢复未确认完成，请在 Windows 资源监视器检查并恢复应用后重启接收端"
        self.app.failure = message
        result = self.app.request({"action": "recover"}, self.state, ValueError)
        self.assertTrue(result["recovered"])
        self.assertEqual("", self.app.failure)
        self.app.failure = message
        self.app.prepare_upgrade()
        self.assertEqual("", self.app.failure)

    def test_active_recovery_still_blocks(self):
        class Running:
            def poll(self):
                return None
        self.app.recovering = Running()
        with self.assertRaises(ValueError):
            self.app.prepare_upgrade()
        with self.assertRaises(ValueError):
            self.app.request({"action": "recover"}, self.state, ValueError)

    def test_no_failure_reports_not_recovered(self):
        result = self.app.request({"action": "recover"}, self.state, ValueError)
        self.assertFalse(result["recovered"])
        self.assertEqual("", self.app.failure)


if __name__ == '__main__':
    unittest.main()


class FreezeWorkerPathTests(unittest.TestCase):
    def test_worker_restores_portable_python_script_path_before_sibling_import(self):
        source = (Path(__file__).resolve().parents[1] / 'windows' / 'app_freeze.py').read_text(encoding='utf-8')
        self.assertLess(source.index('sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))'),
                        source.index('from app_locks import AppLocks'))
