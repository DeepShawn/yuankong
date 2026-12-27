"""No network access or real consent dialogs needed for handshake state tests."""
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
                                     PAIR_PATH=str(Path(folder.name) / 'paired.json'),
                                     _next_pair_prompt=0.0)
        config.start()
        self.addCleanup(config.stop)
        consent = mock.patch.object(agent, '_confirm_pairing', return_value=True)
        self.confirm = consent.start()
        self.addCleanup(consent.stop)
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

    def test_existing_legacy_key_reconnects_without_confirmation_or_record_changes(self):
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
        self.confirm.assert_not_called()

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
        self.confirm.assert_not_called()

    def test_incorrect_legacy_proof_never_prompts_or_discloses_key(self):
        key = '4' * 32
        agent.save_pairs({'test-phone': dict(token=key)})
        ask = self.hello(resume=True)
        with self.assertRaises(agent.RpcError):
            self.hello(proof=self.proof('5' * 32, ask['challenge']))
        self.assertFalse(self.state.authorized)
        self.assertEqual(key, agent.load_pairs()['test-phone']['token'])
        self.confirm.assert_not_called()

    def test_invalid_legacy_record_needs_confirmation_and_cannot_disclose_token(self):
        previous = {'test-phone': {'token': 'old'}}
        agent.save_pairs(previous)
        self.confirm.return_value = False
        with self.assertRaises(agent.RpcError) as ex:
            self.hello(token='old', resume=True)
        self.assertEqual(403, ex.exception.code)
        self.assertFalse(self.state.authorized)
        self.assertEqual(previous, agent.load_pairs())
        self.assertEqual('', self.state.token)
        self.assertNotIn('old', str(ex.exception))
        with self.assertRaises(agent.RpcError) as retry:
            self.hello(client_id='other')
        self.assertEqual(429, retry.exception.code)
        self.confirm.assert_called_once_with('192.0.2.77', 'test-phone')

    def test_new_phone_approval_then_resume_is_socket_bound(self):
        new = self.hello()
        self.assertTrue(new['fresh'])
        self.assertTrue(new['token'].startswith('lc2-'))
        self.assertTrue(self.state.authorized)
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
        self.confirm.assert_called_once()

    def test_invalid_proof_consumes_challenge_and_does_not_change_pairing(self):
        key = self.hello()['token']
        state = self.client()
        ask = self.hello(state, resume=True)
        with self.assertRaises(agent.RpcError):
            self.hello(state, proof='0'*64)
        with self.assertRaises(agent.RpcError):
            self.hello(state, proof=self.proof(key, ask['challenge']))
        self.assertFalse(state.authorized)
        self.assertEqual(key, agent.load_pairs()['test-phone']['token'])
        self.confirm.assert_called_once()

    def test_expired_challenge_and_revocation_fail_closed(self):
        key = self.hello()['token']
        other = self.client()
        ask = self.hello(other, resume=True)
        with mock.patch.object(agent.time, 'monotonic', return_value=other.challenge[2]+1):
            with self.assertRaises(agent.RpcError):
                self.hello(other, proof=self.proof(key, ask['challenge']))
        ask = self.hello(other, resume=True)
        agent.save_pairs({})
        with self.assertRaises(agent.RpcError):
            self.hello(other, proof=self.proof(key, ask['challenge']))
        self.assertFalse(other.authorized)
        self.confirm.assert_called_once()

    def test_old_client_and_invalid_identity_do_not_open_dialog(self):
        for bad in ({'client_id': 'bad\nline'}, {'pairing': 1}, {'client_id': 'a'*129}):
            with self.assertRaises(agent.RpcError):
                self.hello(**bad)
        self.assertFalse(self.state.authorized)
        self.confirm.assert_not_called()

    def test_failure_to_store_pairing_does_not_authorize(self):
        with mock.patch.object(agent, 'save_pairs', side_effect=OSError):
            with self.assertRaises(OSError):
                self.hello()
        self.assertFalse(self.state.authorized)
        self.assertFalse(agent._pair_prompt.locked())

    def test_windows_only_explicit_yes_grants_access(self):
        def send(_server, session, title, ntitle, msg, nmsg, style, timeout, answer, wait):
            self.assertEqual(0xffffffff, session)
            self.assertEqual(len(title.encode('utf-16-le')), ntitle)
            self.assertEqual(len(msg.encode('utf-16-le')), nmsg)
            self.assertIn('192.0.2.77', msg)
            self.assertTrue(style & 0x100)
            self.assertEqual(60, timeout)
            self.assertTrue(wait)
            answer._obj.value = choice
            return success

        native = mock.Mock()
        native.WTSSendMessageW.side_effect = send
        # Call the real function with a fake Windows transport.
        with mock.patch.object(agent, 'IS_WIN', True), mock.patch.object(agent.ctypes, 'WinDLL', create=True, return_value=native):
            for choice, success in [(6, True), (6, False), (7, True), (32000, True)]:
                self.assertEqual(choice == 6 and success, confirm_prompt('192.0.2.77', 'phone'))


confirm_prompt = agent._confirm_pairing
