"""Unique per-install uuid for receivers that share a hostname (and old machine code)."""
import re
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'windows'))
import lan_command_agent as agent


class MachineUuidTests(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.uuid_path = str(Path(self.folder.name) / 'uuid')
        self.old_uuid = agent._machine_uuid
        agent._machine_uuid = ''
        patch = mock.patch.multiple(agent, APP_DIR=self.folder.name, UUID_PATH=self.uuid_path)
        patch.start()
        self.addCleanup(patch.stop)
        self.addCleanup(setattr, agent, '_machine_uuid', self.old_uuid)

    def test_uuid_is_generated_once_and_persisted(self):
        first = agent.machine_uuid()
        self.assertRegex(first, r'^[0-9a-f]{32}$')
        self.assertEqual(first, Path(self.uuid_path).read_text(encoding='utf-8'))
        agent._machine_uuid = ''
        self.assertEqual(first, agent.machine_uuid())

    def test_two_same_named_installations_get_different_uuids(self):
        with mock.patch('platform.node', return_value='WIN-SAME') as _:
            first = agent.machine_uuid()
        other = tempfile.TemporaryDirectory()
        self.addCleanup(other.cleanup)
        agent._machine_uuid = ''
        with mock.patch.multiple(agent, APP_DIR=other.name,
                                 UUID_PATH=str(Path(other.name) / 'uuid')), \
                mock.patch('platform.node', return_value='WIN-SAME'):
            second = agent.machine_uuid()
        self.assertNotEqual(first, second)

    def test_fresh_uuid_without_file_is_stable_after_write(self):
        self.assertFalse(Path(self.uuid_path).exists())
        value = agent.machine_uuid()
        self.assertTrue(Path(self.uuid_path).exists())
        self.assertEqual(value, agent.machine_uuid())

    def test_corrupt_file_is_replaced(self):
        for data in (b'not-a-uuid', b'\xff\xfe'):
            agent._machine_uuid = ''
            Path(self.uuid_path).write_bytes(data)
            self.assertRegex(agent.machine_uuid(), r'^[0-9a-f]{32}$')

    def test_hello_reports_uuid_next_to_legacy_machine_code(self):
        state = agent.ClientState(None, ('192.0.2.77', 4000))
        with mock.patch.object(agent, 'PAIR_PATH', str(Path(self.folder.name) / 'paired.json')), \
                mock.patch.object(agent, '_next_pair_prompt', 0), \
                mock.patch.object(agent, '_confirm_pairing', return_value=True):
            response = agent._handle_hello(state, dict(client_id='uuid-probe', pairing=2),
                                           {'name': 'Test PC'})
        self.assertTrue(response['ok'])
        self.assertRegex(response['uuid'], r'^[0-9a-f]{32}$')
        self.assertEqual(agent.machine_uuid(), response['uuid'])
        self.assertRegex(response['agent_id'], r'^[0-9a-f]{10}$')


if __name__ == '__main__':
    unittest.main()
