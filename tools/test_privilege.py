"""High-privilege acquisition status; the phone never pops UAC on the computer."""
import sys
import tempfile
import unittest
import unittest.mock
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'windows'))
from privilege import Privilege


def fail(message):
    raise ValueError(message)


class PrivilegeTests(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.program = Path(self.folder.name)

    def level(self, admin=False, system=False, debug=False):
        return Privilege(lambda: admin, str(self.program), self.folder.name,
                         system=lambda: system, debug=lambda: debug)

    def test_status_reports_admin_and_debug_privilege(self):
        p = self.level(admin=True, system=False, debug=True)
        result = p.request({'action': 'status'}, fail)
        self.assertTrue(result['admin'])
        self.assertFalse(result['system'])
        self.assertTrue(result['debug'])
        user = self.level(admin=False)
        self.assertFalse(user.request({'action': 'status'}, fail)['debug'])

    def test_already_admin_does_not_prompt(self):
        with unittest.mock.patch('os.name', 'nt'):
            result = self.level(admin=True).request({'action': 'elevate'}, fail)
        self.assertFalse(result['requested'])
        self.assertIn('已是管理员', result['message'])

    def test_standard_user_elevation_never_pops_a_window(self):
        with unittest.mock.patch('os.name', 'nt'), \
                unittest.mock.patch('subprocess.run') as run:
            result = self.level(admin=False).request({'action': 'elevate'}, fail)
        self.assertFalse(result['requested'])
        self.assertIn('Start.exe', result['message'])
        self.assertIn('不会让电脑弹出任何窗口', result['message'])
        run.assert_not_called()

    def test_invalid_actions_and_parameters_are_rejected(self):
        p = self.level()
        with self.assertRaises(ValueError):
            p.request({'action': 'nope'}, fail)
        with self.assertRaises(ValueError):
            p.request({'action': 'status', 'extra': 1}, fail)


if __name__ == '__main__':
    unittest.main()
