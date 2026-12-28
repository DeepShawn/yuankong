"""Hidden Windows hotspot entries keep LanCmd's tethering control and stay reversible."""
import hashlib
import json
from pathlib import Path
import sys
import tempfile
import time
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'windows'))
from hotspot_visibility import (HotspotVisibility, PINNED_PATH, POLICY_NAME, POLICY_PATH, QUICK_ACTION,
                                QUICK_PATH, SIMPLIFY_NAME, SIMPLIFY_PATH, page_hidden,
                                policy_value)
from network_management import NetworkAuthorization, NetworkManagement, WindowsNetwork, validate


class Error(Exception):
    pass


class FakeRegistry:
    """Mimics winreg: an empty REG_NONE reads back as (None, ...) but still exists."""

    def __init__(self):
        self.data = {}
        self.paths = set()

    def read(self, hive, path, name):
        value, kind = self.data.get((hive, path, name), (None, None))
        return (None, "other") if kind == "none" else (value, kind)

    def exists(self, hive, path, name):
        return (hive, path, name) in self.data

    def values(self, hive, path):
        if (hive, path) not in self.paths:
            return None
        return [(name, value, kind) for (h, p, name), (value, kind) in self.data.items()
                if h == hive and p == path]

    def write(self, hive, path, name, value, kind):
        self.data[(hive, path, name)] = (value, kind)
        self.paths.add((hive, path))

    def delete(self, hive, path, name):
        self.data.pop((hive, path, name), None)


class HotspotVisibilityTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.registry = FakeRegistry()
        self.view = HotspotVisibility(self.folder / 'hotspot-visibility.json',
                                      registry=self.registry, admin=lambda: True,
                                      build=lambda: 19045)

    def policy(self):
        return self.registry.read('machine', POLICY_PATH, POLICY_NAME)[0]

    def unpinned(self):
        return self.registry.exists('user', QUICK_PATH, QUICK_ACTION)

    def test_hide_appends_to_existing_policy_and_restores_only_its_page(self):
        self.registry.write('machine', POLICY_PATH, POLICY_NAME, 'hide:network-proxy', 'string')
        result = self.view.set_hidden(True)
        self.assertTrue(result['confirmed'])
        self.assertTrue(result['hidden'])
        self.assertTrue(result['quick_action_hidden'])
        self.assertEqual('Hide:network-proxy;network-mobilehotspot', self.policy())
        result = self.view.set_hidden(False)
        self.assertTrue(result['confirmed'])
        self.assertFalse(result['hidden'])
        self.assertEqual('Hide:network-proxy', self.policy())
        self.assertFalse(self.unpinned())

    def test_hide_creates_and_removes_only_its_own_policy_value(self):
        self.view.set_hidden(True)
        self.assertEqual('Hide:network-mobilehotspot', self.policy())
        self.assertTrue(self.unpinned())
        self.assertTrue(json.loads((self.folder / 'hotspot-visibility.json').read_text())['quick_action'])
        self.view.set_hidden(False)
        self.assertIsNone(self.policy())
        self.assertFalse(self.unpinned())
        self.assertFalse(json.loads((self.folder / 'hotspot-visibility.json').read_text())['quick_action'])

    def test_lowercase_hide_from_previous_version_is_normalized_in_both_scopes(self):
        self.registry.write('machine', POLICY_PATH, POLICY_NAME, 'hide:network-mobilehotspot', 'string')
        status = self.view.status()
        self.assertTrue(status['hidden'])
        self.assertEqual('Hide:network-mobilehotspot',
                         self.registry.read('machine', POLICY_PATH, POLICY_NAME)[0])
        self.assertEqual('Hide:network-mobilehotspot',
                         self.registry.read('user', POLICY_PATH, POLICY_NAME)[0])

    def test_per_user_policy_scope_is_written_and_removed_too(self):
        self.view.set_hidden(True)
        self.assertEqual('Hide:network-mobilehotspot',
                         self.registry.read('user', POLICY_PATH, POLICY_NAME)[0])
        self.view.set_hidden(False)
        self.assertIsNone(self.registry.read('user', POLICY_PATH, POLICY_NAME)[0])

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
        self.assertTrue(self.view.status()['quick_action_hidden'])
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
        self.assertTrue(self.registry.exists('user', QUICK_PATH, 'Microsoft.QuickAction.WiFi'))
        self.assertEqual((b'', 'none'),
                         self.registry.data[('user', QUICK_PATH, 'Microsoft.QuickAction.WiFi')])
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


class SimplifyQuickSettingsTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.registry = FakeRegistry()
        self.view = HotspotVisibility(Path(folder.name) / 'hotspot-visibility.json',
                                      registry=self.registry, admin=lambda: True,
                                      build=lambda: 26100)

    def simplify(self):
        return self.registry.read('machine', SIMPLIFY_PATH, SIMPLIFY_NAME)

    def test_windows_11_enables_and_restores_simplified_quick_settings(self):
        result = self.view.set_hidden(True)
        self.assertTrue(result['confirmed'])
        self.assertTrue(result['quick_settings_simplified'])
        self.assertEqual((1, 'dword'), self.simplify())
        self.assertIn('简化快速设置', result['message'])
        status = self.view.status()
        self.assertTrue(status['quick_action_hidden'])
        self.assertTrue(status['quick_settings_simplified'])
        result = self.view.set_hidden(False)
        self.assertTrue(result['confirmed'])
        self.assertEqual((None, None), self.simplify())
        self.assertFalse(self.view.status()['quick_settings_simplified'])

    def test_windows_10_never_writes_the_windows_11_policy(self):
        old = HotspotVisibility(self.view.path, registry=self.registry,
                                admin=lambda: True, build=lambda: 19045)
        result = old.set_hidden(True)
        self.assertTrue(result['confirmed'])
        self.assertEqual((None, None), self.simplify())
        self.assertTrue(result['quick_action_unpinned'])
        self.assertFalse(result['quick_settings_simplified'])

    def test_upgraded_install_finishes_hiding_quick_settings(self):
        old = HotspotVisibility(self.view.path, registry=self.registry,
                                admin=lambda: True, build=lambda: 19045)
        old.set_hidden(True)
        self.assertFalse(old.status()['quick_settings_simplified'])
        status = self.view.status()
        self.assertTrue(status['quick_settings_simplified'])
        self.assertEqual((1, 'dword'), self.simplify())

    def test_policy_created_elsewhere_is_never_removed_on_restore(self):
        self.registry.write('machine', SIMPLIFY_PATH, SIMPLIFY_NAME, 1, 'dword')
        result = self.view.set_hidden(False)
        self.assertFalse(result['confirmed'])
        self.assertEqual((1, 'dword'), self.simplify())
        self.assertIn('其他策略', result['notice'])


class Windows10PinnedTest(unittest.TestCase):
    TETHER = 'SystemSettings_Network_Tethering_QuickAction'

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.registry = FakeRegistry()
        self.registry.write('user', PINNED_PATH, '1', 'QuickActions_Launcher_AvailableNetworks', 'string')
        self.registry.write('user', PINNED_PATH, '17', self.TETHER, 'string')
        self.view = HotspotVisibility(Path(folder.name) / 'hotspot-visibility.json',
                                      registry=self.registry, admin=lambda: True, build=lambda: 19045)

    def pinned(self):
        items = self.registry.values('user', PINNED_PATH) or []
        return {name: value for name, value, _ in items}

    def test_status_reports_the_visible_tethering_button(self):
        status = self.view.status()
        self.assertFalse(status['quick_action_hidden'])
        self.assertIn(self.TETHER, self.pinned().values())

    def test_hide_removes_only_the_tethering_entry_and_restores_it(self):
        result = self.view.set_hidden(True)
        self.assertTrue(result['confirmed'])
        self.assertTrue(result['quick_action_hidden'])
        self.assertNotIn(self.TETHER, self.pinned().values())
        self.assertEqual('QuickActions_Launcher_AvailableNetworks', self.pinned()['1'])
        result = self.view.set_hidden(False)
        self.assertTrue(result['confirmed'])
        self.assertEqual(self.TETHER, self.pinned()['17'])
        self.assertFalse(self.view.status()['quick_action_hidden'])

    def test_unpinned_record_alone_does_not_count_as_hidden_on_windows_10(self):
        self.registry.write('user', QUICK_PATH, QUICK_ACTION, b'', 'none')
        self.assertFalse(self.view.status()['quick_action_hidden'])
        result = self.view.set_hidden(True)
        self.assertTrue(result['quick_action_hidden'])
        self.assertNotIn(self.TETHER, self.pinned().values())

    def test_upgrade_heals_the_pinned_entry_when_lancmd_owns_the_hide(self):
        self.registry.write('user', POLICY_PATH, POLICY_NAME, 'Hide:network-mobilehotspot', 'string')
        (Path(self.view.path).write_text('{"quick_action": true}'))
        status = self.view.status()
        self.assertTrue(status['quick_action_hidden'])
        self.assertNotIn(self.TETHER, self.pinned().values())


class Windows10DefaultPinsTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.registry = FakeRegistry()
        self.registry.paths.add(('user', PINNED_PATH))  # key exists, no values yet
        self.view = HotspotVisibility(Path(folder.name) / 'hotspot-visibility.json',
                                      registry=self.registry, admin=lambda: True, build=lambda: 19045)

    def test_empty_pinned_list_means_defaults_still_show_the_button(self):
        self.assertFalse(self.view.status()['quick_action_hidden'])

    def test_hide_writes_default_pins_without_tethering_and_restores(self):
        result = self.view.set_hidden(True)
        self.assertTrue(result['confirmed'])
        self.assertTrue(result['quick_action_hidden'])
        items = {name: value for name, value, _ in self.registry.values('user', PINNED_PATH)}
        self.assertEqual({
            '0': 'QuickActions_Launcher_AvailableNetworks',
            '1': 'SystemSettings_Radio_IsAirplaneModeEnabled',
        }, items)
        result = self.view.set_hidden(False)
        self.assertTrue(result['confirmed'])
        self.assertEqual([], self.registry.values('user', PINNED_PATH))
        self.assertFalse(self.view.status()['quick_action_hidden'])

    def test_upgrade_replaces_the_older_full_default_list(self):
        self.registry.write('user', PINNED_PATH, '0', 'SystemSettings_ShellMode_Toggle', 'string')
        self.registry.write('user', PINNED_PATH, '2', 'SystemSettings_Launcher_QuickNote', 'string')
        self.registry.write('user', POLICY_PATH, POLICY_NAME, 'Hide:network-mobilehotspot', 'string')
        Path(self.view.path).write_text('{"quick_action": true, "pinned_defaults": true}')
        status = self.view.status()
        self.assertTrue(status['quick_action_hidden'])
        items = {name: value for name, value, _ in self.registry.values('user', PINNED_PATH)}
        self.assertEqual({'0': 'QuickActions_Launcher_AvailableNetworks',
                          '1': 'SystemSettings_Radio_IsAirplaneModeEnabled'}, items)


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
        self.assertEqual('Hide:network-proxy;network-mobilehotspot', value)
        value, hidden, _ = policy_value(value, False)
        self.assertFalse(hidden)
        self.assertEqual('Hide:network-proxy', value)
        self.assertEqual((None, False, ''), policy_value('hide:network-mobilehotspot', False))
        self.assertEqual(('Hide:network-mobilehotspot', True, ''), policy_value(None, True))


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
        self.assertTrue(registry.exists('user', QUICK_PATH, QUICK_ACTION))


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
