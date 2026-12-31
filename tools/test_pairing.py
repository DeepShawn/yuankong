import base64
from concurrent.futures import ThreadPoolExecutor
import os
import time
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

    def invite(self, code="00456789", lifetime=120):
        path = self.root / "pairing.code"
        path.write_bytes(f"{os.getpid()} {int(time.time()) + lifetime} {code}".encode())
        return path

    def enroll(self, code=b"00456789", cert=None):
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.load_verify_locations(cafile=str(self.root / "host.pem"))
        server, client = socket.socketpair()
        client.settimeout(4)
        worker = threading.Thread(target=agent.serve_client, args=(server, ("127.0.0.1", 1), {"name": "test"}))
        worker.start()
        self.addCleanup(worker.join, 5)
        with client:
            client.sendall(b"P")
            with context.wrap_socket(client) as tls:
                tls.sendall(code + b" " + base64.b64encode(cert or self.phone) + b"\n")
                with tls.makefile("rb") as stream:
                    return stream.readline(80).strip()

    def test_one_time_code_then_only_mutual_tls(self):
        device_tls.key_path(self.root, self.ident).unlink()
        path = self.invite()
        self.assertEqual(b"denied", self.enroll(b"00456788"))
        self.assertFalse(list(device_tls.authorized(self.root)))
        self.assertEqual(self.ident.encode(), self.enroll())
        self.assertFalse(path.exists())
        with self.assertRaises(OSError):
            self.enroll()
        self.assertTrue(self.connect(self.client)("hello", pairing=3)["ok"])

    def test_expiry_attempt_limit_and_cancellation(self):
        device_tls.key_path(self.root, self.ident).unlink()
        self.invite(lifetime=-1)
        with self.assertRaises(OSError):
            self.enroll()
        path = self.invite()
        for _ in range(5):
            self.assertEqual(b"denied", self.enroll(b"98765432"))
        self.assertFalse(path.exists())
        with self.assertRaises(OSError):
            self.enroll()
        self.invite("11223344")
        old = device_tls.invitation(self.root)
        path.unlink()
        self.assertIsNone(device_tls.redeem(self.root, old, b"11223344", base64.b64encode(self.phone)))
        self.invite("99887766")
        self.assertIsNone(device_tls.redeem(self.root, old, b"11223344", base64.b64encode(self.phone)))
        self.assertFalse(list(device_tls.authorized(self.root)))

    def test_two_concurrent_attempts_only_one_can_win(self):
        device_tls.key_path(self.root, self.ident).unlink()
        self.invite()
        offer = device_tls.invitation(self.root)
        other = phone()[1].public_bytes(enc.Encoding.DER)
        with ThreadPoolExecutor(max_workers=2) as pool:
            results = list(pool.map(lambda der: device_tls.redeem(
                self.root, offer, b"00456789", base64.b64encode(der)), (self.phone, other)))
        self.assertEqual(1, results.count(None))
        self.assertEqual(1, len(list(device_tls.authorized(self.root))))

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
        offer = self.invite()
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.load_verify_locations(cafile=str(self.root / "host.pem"))
        with self.assertRaises((OSError, EOFError)):
            self.connect(context)("hello", pairing=3)
        self.assertTrue(offer.exists())
        self.assertEqual([self.ident], list(dict(device_tls.authorized(self.root))))

    def test_revoke_live_and_new_sessions_then_explicit_import(self):
        call = self.connect(self.client)
        self.assertTrue(call("hello", pairing=3)["ok"])
        with redirect_stdout(StringIO()) as output:
            self.assertEqual(0, agent.manage_keys(["--revoke-key", self.ident]))
        self.assertIn((self.root / "pin.txt").read_text(), output.getvalue())
        with self.assertRaises((OSError, EOFError)):
            call("ping")
        with self.assertRaises((OSError, EOFError)):
            self.connect(self.client)("hello", pairing=3)
        path = self.root / "phone.txt"
        path.write_text(base64.b64encode(self.phone).decode("ascii"))
        with redirect_stdout(StringIO()) as output:
            self.assertEqual(0, agent.manage_keys(["--authorize-key", str(path)]))
        self.assertIn(self.ident, output.getvalue())
        self.assertIn((self.root / "pin.txt").read_text(), output.getvalue())
        self.assertTrue(self.connect(self.client)("hello", pairing=3)["ok"])

    def test_corrupt_identity_not_replaced_and_invalid_keys_rejected(self):
        path = self.root / "host.pem"
        path.write_bytes(b"broken")
        with self.assertRaises(ValueError):
            device_tls.host_identity(self.root)
        self.assertEqual(b"broken", path.read_bytes())
        with self.assertRaises(ValueError):
            device_tls.authorize(self.root, "invalid!")
        with self.assertRaises(ValueError):
            device_tls.key_path(self.root, "../host")


if __name__ == "__main__":
    unittest.main()
