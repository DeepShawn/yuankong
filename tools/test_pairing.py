from contextlib import redirect_stdout
from io import StringIO
import json
from pathlib import Path
import socket
import ssl
import tempfile
import threading
import unittest
from unittest import mock

from pairing_fixture import device_tls, seed, phone, enc
import lan_command_agent as agent


class DeviceAuthTests(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        (self.root / "agent.json").write_text('{"bind":"127.0.0.1"}')
        self.client = seed(self.root)
        self.phone = (self.root / "phone.der").read_bytes()
        self.ident = device_tls.fingerprint(self.phone)
        patch = mock.patch.object(agent, "APP_DIR", str(self.root))
        patch.start()
        self.addCleanup(patch.stop)
        uuid = mock.patch.object(agent, "machine_uuid", return_value="b" * 32)
        uuid.start()
        self.addCleanup(uuid.stop)

    def connect(self, context=None):
        server, client = socket.socketpair()
        client.settimeout(4)
        worker = threading.Thread(target=agent.serve_client, args=(server, ("127.0.0.1", 1), {"name": "test"}))
        worker.start()
        self.addCleanup(worker.join, 5)
        self.addCleanup(client.close)
        if context:
            client = context.wrap_socket(client)
            self.addCleanup(client.close)
        stream = client.makefile("rwb", buffering=0)
        self.addCleanup(stream.close)
        def call(cmd, **fields):
            stream.write(json.dumps(dict(cmd=cmd, **fields)).encode() + b"\n")
            stream.flush()
            line = stream.readline()
            if not line:
                raise EOFError()
            return json.loads(line)
        return call

    def test_approved_key_reconnects_no_bearer_credentials(self):
        pin = device_tls.host_identity(self.root)
        self.assertEqual((self.root / "pin.txt").read_text(), pin)
        for _ in range(2):
            call = self.connect(self.client)
            self.assertEqual(401, call("ping")["ecode"])
            reply = call("hello", pairing=3)
            self.assertTrue(reply["ok"])
            self.assertNotIn("token", reply)
            self.assertTrue(call("ping")["ok"])
            self.assertEqual(409, call("hello", pairing=3, expected_uuid="bad")["ecode"])
            self.assertEqual(401, call("ping")["ecode"])
            self.assertEqual(426, call("hello", pairing=3, client_id="forged")["ecode"])

    def test_plaintext_and_legacy_tokens_denied(self):
        (self.root / "paired.json").write_text('{"phone":{"token":"old"}}')
        with self.assertRaises((OSError, EOFError)):
            self.connect()("hello", pairing=2, token="old")
        self.assertEqual(426, self.connect(self.client)("hello", pairing=2, token="old")["ecode"])

    def test_certificate_with_same_name_is_not_trusted(self):
        key, cert = phone()
        bundle = self.root / "unknown.pem"
        bundle.write_bytes(cert.public_bytes(enc.Encoding.PEM) +
                           key.private_bytes(enc.Encoding.PEM, enc.PrivateFormat.PKCS8, enc.NoEncryption()))
        self.client.load_cert_chain(bundle)
        with self.assertRaises((OSError, EOFError)):
            self.connect(self.client)("hello", pairing=3)
        self.assertEqual([self.ident], list(dict(device_tls.authorized(self.root))))

    def test_no_client_key_never_enrolls(self):
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.load_verify_locations(cafile=str(self.root / "host.pem"))
        with self.assertRaises((OSError, EOFError)):
            self.connect(context)("hello", pairing=3)
        self.assertEqual([self.ident], list(dict(device_tls.authorized(self.root))))

    def test_revoke_live_and_new_sessions_then_copy_back_without_restart(self):
        call = self.connect(self.client)
        self.assertTrue(call("hello", pairing=3)["ok"])
        with redirect_stdout(StringIO()) as output:
            self.assertEqual(0, agent.manage_keys(["--revoke-key", self.ident]))
        self.assertIn((self.root / "pin.txt").read_text(), output.getvalue())
        with self.assertRaises((OSError, EOFError)):
            call("ping")
        with self.assertRaises((OSError, EOFError)):
            self.connect(self.client)("hello", pairing=3)
        path = device_tls.key_dir(self.root) / "My phone (1).der"
        path.write_bytes(self.phone)
        with redirect_stdout(StringIO()) as output:
            self.assertEqual(0, agent.manage_keys(["--list-keys"]))
        self.assertIn(self.ident, output.getvalue())
        self.assertIn((self.root / "pin.txt").read_text(), output.getvalue())
        self.assertTrue(self.connect(self.client)("hello", pairing=3)["ok"])

    def test_replacing_a_file_revokes_the_old_connection(self):
        grant = device_tls.key_dir(self.root) / "test-phone.der"
        call = self.connect(self.client)
        self.assertTrue(call("hello", pairing=3)["ok"])
        grant.write_bytes(phone()[1].public_bytes(enc.Encoding.DER))
        with self.assertRaises((OSError, EOFError)):
            call("ping")
        with self.assertRaises((OSError, EOFError)):
            self.connect(self.client)("hello", pairing=3)

    def test_duplicates_and_incomplete_transfers(self):
        directory = device_tls.key_dir(self.root)
        (directory / "renamed.der").write_bytes(self.phone)
        (directory / "partial.der").write_bytes(self.phone[:24])
        (directory / "oversize.der").write_bytes(b"f" * 8193)
        (directory / "ignored.tmp").write_bytes(phone()[1].public_bytes(enc.Encoding.DER))
        self.assertEqual([self.ident], list(dict(device_tls.authorized(self.root))))
        self.assertTrue(self.connect(self.client)("hello", pairing=3)["ok"])
        device_tls.revoke(self.root, self.ident)
        self.assertFalse(list(device_tls.authorized(self.root)))
        self.assertTrue((directory / "partial.der").is_file())

    def test_corrupt_identity_not_replaced_and_invalid_keys_rejected(self):
        path = self.root / "host.pem"
        path.write_bytes(b"broken")
        with self.assertRaises(ValueError):
            device_tls.host_identity(self.root)
        self.assertEqual(b"broken", path.read_bytes())
        with self.assertRaises(ValueError):
            device_tls.revoke(self.root, "../host")


if __name__ == "__main__":
    unittest.main()
