"""High-privilege acquisition: status and the UAC elevation hand-off on Windows."""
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
        self.calls = []

    def start_exe(self, exists=True):
        if exists:
            (self.program / 'Start.exe').write_bytes(b'MZ')
        return self.program

    def level(self, admin=False, system=False, debug=False):
        def shell(program, params, directory):
            self.calls.append((program, params, directory))
            return 42  # ShellExecuteW > 32: accepted
        return Privilege(lambda: admin, str(self.program), self.folder.name,
                         shell=shell, system=lambda: system, debug=lambda: debug)

    def test_status_reports_admin_and_debug_privilege(self):
        self.start_exe()
        p = self.level(admin=True, system=False, debug=True)
        result = p.request({'action': 'status'}, fail)
        self.assertTrue(result['admin'])
        self.assertFalse(result['system'])
        self.assertTrue(result['debug'])
        self.assertTrue(result['start_exists'])
        user = self.level(admin=False)
        self.assertFalse(user.request({'action': 'status'}, fail)['debug'])

    def test_already_admin_does_not_prompt_uac(self):
        self.start_exe()
        with unittest.mock.patch('os.name', 'nt'):
            result = self.level(admin=True).request({'action': 'elevate'}, fail)
        self.assertFalse(result['requested'])
        self.assertIn('已是管理员', result['message'])
        self.assertEqual([], self.calls)

    def test_elevate_prompts_start_exe_with_original_profile_dir(self):
        self.start_exe()
        with unittest.mock.patch('os.name', 'nt'), \
                unittest.mock.patch.dict('os.environ', {'APPDATA': r'C:\Users\测试\AppData\Roaming'}):
            result = self.level(admin=False).request({'action': 'elevate'}, fail)
        self.assertTrue(result['requested'])
        self.assertEqual(1, len(self.calls))
        program, params, directory = self.calls[0]
        self.assertTrue(program.endswith('Start.exe'))
        self.assertIn('--restart-admin', params)
        self.assertIn('--profile-appdata', params)
        self.assertIn(r'C:\Users\测试\AppData\Roaming', params)
        self.assertEqual(str(self.program), directory)

    def test_missing_or_failed_elevation_is_reported(self):
        self.start_exe(exists=False)
        with unittest.mock.patch('os.name', 'nt'):
            with self.assertRaises(ValueError):
                self.level(admin=False).request({'action': 'elevate'}, fail)
            self.start_exe()
            p = self.level(admin=False)
            p.shell = lambda *a: 5  # ShellExecuteW error code
            with self.assertRaises(ValueError):
                p.request({'action': 'elevate'}, fail)

    def test_invalid_actions_and_parameters_are_rejected(self):
        p = self.level()
        with self.assertRaises(ValueError):
            p.request({'action': 'nope'}, fail)
        with self.assertRaises(ValueError):
            p.request({'action': 'status', 'extra': 1}, fail)


if __name__ == '__main__':
    unittest.main()
