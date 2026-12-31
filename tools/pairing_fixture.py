"""Ephemeral credentials for a loopback-only receiver and JVM/Python tests."""
import datetime
import json
from pathlib import Path
import ssl
import sys

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization as enc
from cryptography.hazmat.primitives.asymmetric import ec

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "windows"))
import device_tls


def phone():
    key = ec.generate_private_key(ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "Test phone")])
    now = datetime.datetime.now(datetime.timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name)
            .public_key(key.public_key()).serial_number(x509.random_serial_number())
            .not_valid_before(now - datetime.timedelta(days=1))
            .not_valid_after(now + datetime.timedelta(days=1)).sign(key, hashes.SHA256()))
    return key, cert


def seed(config_dir):
    folder = Path(config_dir)
    if json.loads((folder / 'agent.json').read_text(encoding='utf-8')).get('bind') != '127.0.0.1':
        raise ValueError("Use an isolated loopback test receiver")
    if (folder / "host.pem").exists():
        raise ValueError("Use a new test directory")
    pin = device_tls.host_identity(folder)
    (folder / "pin.txt").write_text(pin, encoding="ascii")
    key, cert = phone()
    der = cert.public_bytes(enc.Encoding.DER)
    (folder / "phone.der").write_bytes(der)
    (folder / "test.pk8").write_bytes(key.private_bytes(enc.Encoding.DER, enc.PrivateFormat.PKCS8, enc.NoEncryption()))
    bundle = folder / "test.pem"
    bundle.write_bytes(cert.public_bytes(enc.Encoding.PEM) +
                       key.private_bytes(enc.Encoding.PEM, enc.PrivateFormat.PKCS8, enc.NoEncryption()))
    grants = device_tls.key_dir(folder)
    grants.mkdir(exist_ok=True)
    (grants / "test-phone.der").write_bytes(der)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    context.check_hostname = False
    context.load_verify_locations(cafile=str(folder / "host.pem"))
    context.load_cert_chain(bundle)
    return context


if __name__ == '__main__':
    seed(sys.argv[1])
