"""New enrollment requires local approval. Reconnection requires a valid proof."""
import hashlib
import hmac
from pathlib import Path
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'windows'))
import lan_command_agent as agent


class PairingTests(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        config = mock.patch.multiple(agent, APP_DIR=folder.name,
                                     UUID_PATH=str(Path(folder.name) / 'uuid'),
                                     _machine_uuid='', _next_pair_prompt=0.0,
                                     PAIR_PATH=str(Path(folder.name) / 'paired.json'))
        config.start()
        self.addCleanup(config.stop)
        confirmation = mock.patch.object(agent, '_confirm_pairing', return_value=True)
        self.confirm = confirmation.start()
        self.addCleanup(confirmation.stop)
        self.state = self.client()

    def client(self):
        return agent.ClientState(None, ('192.0.2.77', 4000))

    def hello(self, state=None, **args):
        request = dict(client_id='test-phone', pairing=2)
        request.update(args)
        return agent._handle_hello(state or self.state, request, {'name': 'Test PC'})

    @staticmethod
    def proof(key, challenge):
        return hmac.new(key.encode('ascii'), challenge.encode('ascii'), hashlib.sha256).hexdigest()

    def test_denial_preserves_existing_pair_and_limits_repeat_prompts(self):
        saved = {'test-phone': dict(approved=True, token='lc2-' + 'a' * 64)}
        agent.save_pairs(saved)
        self.confirm.return_value = False
        with self.assertRaises(agent.RpcError) as error:
            self.hello(resume=False)
        self.assertEqual(403, error.exception.code)
        self.confirm.assert_called_once_with('192.0.2.77', 'test-phone', True)
        with self.assertRaises(agent.RpcError) as error:
            self.hello()
        self.assertEqual(429, error.exception.code)
        self.assertFalse(self.state.authorized)
        self.assertEqual(saved, agent.load_pairs())

    def test_new_phone_registers_after_local_confirmation(self):
        result = self.hello(client='新手机')
        self.confirm.assert_called_once_with('192.0.2.77', 'test-phone', False)
        self.assertTrue(result['ok'])
        self.assertTrue(result['fresh'])
        self.assertTrue(result['token'].startswith('lc2-'))
        self.assertTrue(self.state.authorized)
        record = agent.load_pairs()['test-phone']
        self.assertEqual(result['token'], record['token'])
        self.assertTrue(record['approved'])
        self.assertEqual('新手机', record['name'])
        self.assertEqual('192.0.2.77', record['peer'])
        self.assertEqual('', self.state.challenge or '')

    def test_only_the_approved_device_is_replaced(self):
        old = dict(approved=True, token='lc2-' + 'b' * 64)
        agent.save_pairs({'test-phone': old, 'another-phone': old})
        result = self.hello(resume=True, replace_pairing=True, expected_uuid=agent.machine_uuid())
        self.assertNotEqual(old['token'], result['token'])
        self.assertEqual(old, agent.load_pairs()['another-phone'])
        self.confirm.assert_called_once_with('192.0.2.77', 'test-phone', True)

    def test_wrong_computer_never_prompts_or_enrolls(self):
        with self.assertRaises(agent.RpcError) as error:
            self.hello(expected_uuid='different')
        self.assertEqual(409, error.exception.code)
        self.assertFalse(self.state.authorized)
        self.confirm.assert_not_called()

    def test_secondary_connection_cannot_enroll_or_replace_after_a_reset(self):
        with self.assertRaises(agent.RpcError) as error:
            self.hello(resume=True, resume_only=True)
        self.assertEqual(401, error.exception.code)
        self.confirm.assert_not_called()
        self.assertFalse(self.state.authorized)
        self.assertEqual({}, agent.load_pairs())

    def test_concurrent_reset_cannot_be_undone_by_pending_confirmation(self):
        agent.save_pairs({'test-phone': dict(token='1' * 32)})
        self.confirm.side_effect = lambda *args: agent.save_pairs({}) or True
        with self.assertRaises(agent.RpcError) as error:
            self.hello()
        self.assertEqual(409, error.exception.code)
        self.assertFalse(self.state.authorized)
        self.assertEqual({}, agent.load_pairs())

    def test_invalid_store_is_not_replaced_and_bom_is_supported(self):
        path = Path(agent.PAIR_PATH)
        for data in (b'{', b'\xff\xff', b'[]'):
            path.write_bytes(data)
            with self.assertRaises(agent.RpcError) as error:
                self.hello()
            self.assertEqual(503, error.exception.code)
            self.assertEqual(data, path.read_bytes())
        path.write_text('{"test-phone":{"token":"' + '1' * 32 + '"}}', encoding='utf-8-sig')
        self.assertIn('challenge', self.hello(resume=True))
        self.confirm.assert_not_called()

    def test_registered_phone_resumes_with_single_use_proof_and_no_key_disclosure(self):
        new = self.hello()
        second = self.client()
        ask = self.hello(second, resume=True)
        self.assertFalse(ask['ok'])
        self.assertNotIn('token', ask)
        self.assertFalse(second.authorized)
        proof = self.proof(new['token'], ask['challenge'])
        with self.assertRaises(agent.RpcError):
            self.hello(self.client(), proof=proof)
        result = self.hello(second, proof=proof)
        self.assertTrue(result['ok'])
        self.assertFalse(result['fresh'])
        self.assertNotIn('token', result)
        self.assertTrue(second.authorized)
        with self.assertRaises(agent.RpcError):
            self.hello(second, proof=proof)
        self.assertFalse(second.authorized)

    def test_existing_legacy_key_reconnects_without_record_changes(self):
        key = '1' * 32
        previous = {'test-phone': dict(token=key, paired_at=123, name='Saved phone')}
        agent.save_pairs(previous)
        record = Path(agent.PAIR_PATH).read_bytes()
        ask = self.hello(resume=True)
        self.assertFalse(ask['ok'])
        self.assertFalse(self.state.authorized)
        self.assertNotIn('token', ask)
        result = self.hello(proof=self.proof(key, ask['challenge']))
        self.assertTrue(result['ok'])
        self.assertFalse(result['fresh'])
        self.assertNotIn('token', result)
        self.assertTrue(self.state.authorized)
        self.assertEqual(key, self.state.token)
        self.assertEqual(record, Path(agent.PAIR_PATH).read_bytes())

    def test_old_phone_with_saved_key_still_connects_and_rejects_missing_or_wrong_key(self):
        key = '2' * 32
        agent.save_pairs({'test-phone': dict(token=key)})
        for token in ('', '3' * 32, None, 5, '字' * 32):
            with self.assertRaises(agent.RpcError):
                self.hello(token=token, pairing=None)
            self.assertFalse(self.state.authorized)
        result = self.hello(token=key, pairing=None)
        self.assertTrue(result['ok'])
        self.assertEqual(key, result['token'])
        self.assertFalse(result['fresh'])
        self.assertTrue(self.state.authorized)
        with self.assertRaises(agent.RpcError):
            self.hello(token=key, client_id='unknown', pairing=None)
        self.assertFalse(self.state.authorized)

    def test_incorrect_legacy_proof_never_discloses_key(self):
        key = '4' * 32
        agent.save_pairs({'test-phone': dict(token=key)})
        ask = self.hello(resume=True)
        with self.assertRaises(agent.RpcError):
            self.hello(proof=self.proof('5' * 32, ask['challenge']))
        self.assertFalse(self.state.authorized)
        self.assertEqual(key, agent.load_pairs()['test-phone']['token'])

    def test_invalid_legacy_record_is_replaced_by_a_new_registered_key(self):
        agent.save_pairs({'test-phone': {'token': 'old'}})
        result = self.hello(token='old', resume=True)
        self.assertTrue(result['ok'])
        self.assertTrue(result['fresh'])
        self.assertRegex(result['token'], r'^lc2-[0-9a-f]{64}$')
        self.assertTrue(self.state.authorized)
        self.assertEqual(result['token'], agent.load_pairs()['test-phone']['token'])
        self.assertNotIn('old', str(result))

    def test_invalid_proof_consumes_challenge_and_does_not_change_registration(self):
        key = self.hello()['token']
        state = self.client()
        ask = self.hello(state, resume=True)
        with self.assertRaises(agent.RpcError):
            self.hello(state, proof='0' * 64)
        with self.assertRaises(agent.RpcError):
            self.hello(state, proof=self.proof(key, ask['challenge']))
        self.assertFalse(state.authorized)
        self.assertEqual(key, agent.load_pairs()['test-phone']['token'])
        self.assertEqual(1, self.confirm.call_count)

    def test_expired_challenge_and_revocation_fail_closed(self):
        key = self.hello()['token']
        other = self.client()
        ask = self.hello(other, resume=True)
        with mock.patch.object(agent.time, 'monotonic', return_value=other.challenge[2] + 1):
            with self.assertRaises(agent.RpcError):
                self.hello(other, proof=self.proof(key, ask['challenge']))
        ask = self.hello(other, resume=True)
        agent.save_pairs({})
        with self.assertRaises(agent.RpcError):
            self.hello(other, proof=self.proof(key, ask['challenge']))
        self.assertFalse(other.authorized)

    def test_old_client_and_invalid_identity_are_still_rejected(self):
        for bad in ({'client_id': 'bad\nline'}, {'pairing': 1}, {'client_id': 'a' * 129}):
            with self.assertRaises(agent.RpcError):
                self.hello(**bad)
        self.assertFalse(self.state.authorized)
        self.assertEqual({}, agent.load_pairs())

    def test_failure_to_store_registration_does_not_authorize(self):
        with mock.patch.object(agent, 'save_pairs', side_effect=OSError):
            with self.assertRaises(OSError):
                self.hello()
        self.assertFalse(self.state.authorized)
        self.assertEqual('', self.state.token)


if __name__ == '__main__':
    unittest.main()
