"""Hidden Windows hotspot entries keep LanCmd's tethering control and stay reversible."""
import hashlib
import json
from pathlib import Path
import sys
import tempfile
import time
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'windows'))
from hotspot_visibility import (HotspotVisibility, POLICY_NAME, POLICY_PATH, QUICK_ACTION,
                                QUICK_PATH, page_hidden, policy_value)
from network_management import NetworkAuthorization, NetworkManagement, WindowsNetwork, validate


class Error(Exception):
    pass


class FakeRegistry:
    def __init__(self):
        self.data = {}

    def read(self, hive, path, name):
        return self.data.get((hive, path, name), (None, None))

    def write(self, hive, path, name, value, kind):
        self.data[(hive, path, name)] = (value, kind)

    def delete(self, hive, path, name):
        self.data.pop((hive, path, name), None)


class HotspotVisibilityTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.registry = FakeRegistry()
        self.view = HotspotVisibility(self.folder / 'hotspot-visibility.json',
                                      registry=self.registry, admin=lambda: True)

    def policy(self):
        return self.registry.read('machine', POLICY_PATH, POLICY_NAME)[0]

    def unpinned(self):
        return self.registry.read('user', QUICK_PATH, QUICK_ACTION)[0] is not None

    def test_hide_appends_to_existing_policy_and_restores_only_its_page(self):
        self.registry.write('machine', POLICY_PATH, POLICY_NAME, 'hide:network-proxy', 'string')
        result = self.view.set_hidden(True)
        self.assertTrue(result['confirmed'])
        self.assertTrue(result['hidden'])
        self.assertTrue(result['quick_action_hidden'])
        self.assertEqual('hide:network-proxy;network-mobilehotspot', self.policy())
        result = self.view.set_hidden(False)
        self.assertTrue(result['confirmed'])
        self.assertFalse(result['hidden'])
        self.assertEqual('hide:network-proxy', self.policy())
        self.assertFalse(self.unpinned())

    def test_hide_creates_and_removes_only_its_own_policy_value(self):
        self.view.set_hidden(True)
        self.assertEqual('hide:network-mobilehotspot', self.policy())
        self.assertTrue(self.unpinned())
        self.assertTrue(json.loads((self.folder / 'hotspot-visibility.json').read_text())['quick_action'])
        self.view.set_hidden(False)
        self.assertIsNone(self.policy())
        self.assertFalse(self.unpinned())
        self.assertFalse(json.loads((self.folder / 'hotspot-visibility.json').read_text())['quick_action'])

    def test_showonly_policy_is_reported_and_never_modified(self):
        self.registry.write('machine', POLICY_PATH, POLICY_NAME, 'showonly:display;network-proxy', 'string')
        result = self.view.set_hidden(True)
        self.assertTrue(result['hidden'])
        self.assertIn('showonly', result['notice'])
        self.assertEqual('showonly:display;network-proxy', self.policy())
        result = self.view.set_hidden(False)
        self.assertFalse(result['confirmed'])
        self.assertTrue(result['hidden'])
        self.assertIn('showonly', result['notice'])
        self.assertEqual('showonly:display;network-proxy', self.policy())

    def test_quick_action_unpinned_elsewhere_is_never_restored_by_lancmd(self):
        self.registry.write('user', QUICK_PATH, QUICK_ACTION, b'', 'none')
        result = self.view.set_hidden(True)
        self.assertTrue(result['confirmed'])
        self.assertTrue(result['quick_action_hidden'])
        result = self.view.set_hidden(False)
        self.assertFalse(result['confirmed'])
        self.assertFalse(result['hidden'])
        self.assertTrue(result['quick_action_hidden'])
        self.assertIn('原本', result['notice'])
        self.assertTrue(self.unpinned())

    def test_other_quick_action_entries_are_untouched(self):
        self.registry.write('user', QUICK_PATH, 'Microsoft.QuickAction.WiFi', b'', 'none')
        self.view.set_hidden(True)
        self.view.set_hidden(False)
        self.assertEqual((b'', 'none'),
                         self.registry.read('user', QUICK_PATH, 'Microsoft.QuickAction.WiFi'))
        self.assertIsNone(self.policy())

    def test_admin_and_explicit_boolean_are_required_before_any_change(self):
        denied = HotspotVisibility(self.folder / 'hotspot-visibility.json',
                                   registry=self.registry, admin=lambda: False)
        with self.assertRaisesRegex(ValueError, '管理员'):
            denied.set_hidden(True)
        self.assertEqual({}, self.registry.data)
        for bad in (1, 'yes', None, 'true'):
            with self.assertRaisesRegex(ValueError, '明确选择'):
                self.view.set_hidden(bad)
        self.assertEqual({}, self.registry.data)

    def test_wrong_value_type_and_unrecognized_policy_do_not_change_registry(self):
        self.registry.write('machine', POLICY_PATH, POLICY_NAME, 1, 'other')
        status = self.view.status()
        self.assertFalse(status['supported'])
        with self.assertRaisesRegex(ValueError, '不是字符串'):
            self.view.set_hidden(True)
        self.registry.write('machine', POLICY_PATH, POLICY_NAME, 'network-mobilehotspot', 'string')
        status = self.view.status()
        self.assertFalse(status['supported'])
        with self.assertRaisesRegex(ValueError, '无法识别'):
            self.view.set_hidden(True)
        self.assertEqual('network-mobilehotspot', self.policy())

    def test_missing_registry_is_reported_as_unsupported_status(self):
        def broken(hive, path, name):
            raise OSError('registry unavailable')
        self.registry.read = broken
        status = self.view.status()
        self.assertFalse(status['supported'])
        self.assertIn('registry unavailable', status['notice'])


class PolicyValueTest(unittest.TestCase):
    def test_page_listing_and_hide_merge_directly(self):
        self.assertFalse(page_hidden(''))
        self.assertTrue(page_hidden('hide:network-mobilehotspot'))
        self.assertTrue(page_hidden('Hide:network-proxy;NETWORK-MOBILEHOTSPOT'))
        self.assertFalse(page_hidden('hide:network-proxy'))
        self.assertTrue(page_hidden('showonly:display'))
        self.assertFalse(page_hidden('showonly:display;network-mobilehotspot'))

    def test_enable_and_disable_are_inverse_on_extra_pages(self):
        value, hidden, _ = policy_value('hide:network-proxy', True)
        self.assertTrue(hidden)
        self.assertEqual('hide:network-proxy;network-mobilehotspot', value)
        value, hidden, _ = policy_value(value, False)
        self.assertFalse(hidden)
        self.assertEqual('hide:network-proxy', value)
        self.assertEqual((None, False, ''), policy_value('hide:network-mobilehotspot', False))
        self.assertEqual(('hide:network-mobilehotspot', True, ''), policy_value(None, True))


class EntryOperationTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.backend = FakeNetwork()
        self.manager = NetworkManagement(self.backend, grace=0,
                                         authorization=NetworkAuthorization(
                                             salt=b'unit-test-salt-01',
                                             verifier=hashlib.pbkdf2_hmac(
                                                 'sha256', b'test-only-network-password',
                                                 b'unit-test-salt-01', NetworkAuthorization.ITERATIONS),
                                             admin=lambda: True))
        self.token = self.manager.request(dict(action='unlock', password='test-only-network-password'),
                                          'phone', Error)['network_token']

    def call(self, **q):
        return self.manager.request(dict(q, network_token=self.token), 'phone', Error)

    def wait(self, ident):
        end = time.monotonic() + 4
        while time.monotonic() < end:
            result = self.call(job=ident)
            if result['job'].get('finished'):
                return result
            time.sleep(.005)
        self.fail('Network worker did not finish')

    def test_hide_entry_runs_as_a_confirmed_network_operation(self):
        ident = self.call(action='submit', area='hotspot', operation='hide_entry',
                          params=dict(enabled=True), confirm=True)['job']['id']
        result = self.wait(ident)['job']
        self.assertEqual('completed', result['status'])
        self.assertTrue(result['result']['confirmed'])
        self.assertEqual([('hotspot', 'hide_entry', dict(enabled=True))], self.backend.calls)

    def test_hide_entry_requires_an_explicit_boolean_before_submit(self):
        with self.assertRaises(Error):
            self.call(action='submit', area='hotspot', operation='hide_entry',
                      params=dict(enabled='yes'), confirm=True)
        self.assertEqual([], self.backend.calls)

    def test_hide_entry_is_only_valid_for_the_hotspot_area(self):
        for area in ('wifi', 'bluetooth', 'adapters'):
            with self.assertRaises(ValueError):
                validate(area, 'hide_entry', dict(enabled=True))

    def test_windows_network_entry_operation_uses_visibility_not_tethering(self):
        registry = FakeRegistry()
        visibility = HotspotVisibility(Path(self.temp.name) / 'hotspot-visibility.json',
                                       registry=registry, admin=lambda: True)
        network = WindowsNetwork()
        network.visibility = visibility
        result = network.perform('hotspot', 'hide_entry', dict(enabled=True), None)
        self.assertTrue(result['confirmed'])
        self.assertTrue(result['hidden'])
        self.assertIsNotNone(registry.read('machine', POLICY_PATH, POLICY_NAME)[0])
        self.assertIsNotNone(registry.read('user', QUICK_PATH, QUICK_ACTION)[0])


class FakeNetwork:
    def __init__(self):
        self.calls = []

    def read(self, area):
        return dict(supported=True, state='On', name='office', clients=[], interfaces=[],
                    devices=[], adapters=[], hardware=[])

    def perform(self, area, operation, params, challenge):
        self.calls.append((area, operation, dict(params)))
        return dict(confirmed=True, message='已隐藏 Windows 移动热点入口')


if __name__ == '__main__':
    unittest.main()
