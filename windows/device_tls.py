"""Mutual TLS with a local, explicit allowlist of phone certificates."""
import datetime
import hashlib
import os
from pathlib import Path
import re
import ssl
import tempfile

from cryptography import x509
from cryptography.exceptions import InvalidSignature, UnsupportedAlgorithm
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec


def fingerprint(der):
    return hashlib.sha256(der).hexdigest()


def host_identity(folder):
    """Publish a complete identity once. Never replace an unreadable key."""
    path = Path(folder) / "host.pem"
    if not path.exists():
        key = ec.generate_private_key(ec.SECP256R1())
        name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "LanCmd")])
        now = datetime.datetime.now(datetime.timezone.utc)
        cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name)
                .public_key(key.public_key()).serial_number(x509.random_serial_number())
                .not_valid_before(now - datetime.timedelta(days=1))
                .not_valid_after(now + datetime.timedelta(days=3650))
                .add_extension(x509.BasicConstraints(ca=False, path_length=None), critical=True)
                .add_extension(x509.ExtendedKeyUsage([x509.ExtendedKeyUsageOID.SERVER_AUTH]), critical=False)
                .sign(key, hashes.SHA256()))
        with tempfile.NamedTemporaryFile(dir=folder, delete=False) as f:
            temp = Path(f.name)
            try:
                f.write(cert.public_bytes(serialization.Encoding.PEM))
                f.write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                          serialization.NoEncryption()))
                f.close()
                try:
                    os.link(temp, path)
                except FileExistsError:
                    pass
            finally:
                f.close()
                temp.unlink()
    cert = x509.load_pem_x509_certificate(path.read_bytes())
    ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER).load_cert_chain(path)
    return cert.fingerprint(hashes.SHA256()).hex()


def key_dir(folder):
    return Path(folder) / "authorized_keys"


def _read_key(path):
    # A file being copied or replaced must not interrupt unrelated devices.
    try:
        if path.is_symlink() or not path.is_file():
            return None
        with path.open("rb") as stream:
            der = stream.read(8193)
        return der if 0 < len(der) <= 8192 else None
    except OSError:
        return None


def _certificates(folder):
    """Trust only self-signed P-256 public certificates that the owner placed here."""
    now = datetime.datetime.now(datetime.timezone.utc)
    for path in sorted(key_dir(folder).glob("*.der")):
        der = _read_key(path)
        if not der:
            continue
        try:
            cert = x509.load_der_x509_certificate(der)
            public = cert.public_key()
            if not isinstance(public, ec.EllipticCurvePublicKey) or not isinstance(public.curve, ec.SECP256R1):
                continue
            cert.verify_directly_issued_by(cert)
            if not cert.not_valid_before_utc <= now < cert.not_valid_after_utc:
                continue
        except (ValueError, InvalidSignature, UnsupportedAlgorithm):
            continue
        yield path, der


def authorized(folder):
    # File transfer apps may rename a file. Identity comes from its contents.
    return {fingerprint(der): der for _, der in _certificates(folder)}.items()


def revoke(folder, ident):
    if not re.fullmatch("[0-9a-f]{64}", ident):
        raise ValueError("需要 64 位手机证书 SHA-256 指纹")
    matches = [path for path, der in _certificates(folder) if fingerprint(der) == ident]
    if not matches:
        raise ValueError("未找到该手机的公钥文件")
    for path in matches:
        if still_authorized(path, ident):
            path.unlink()


def still_authorized(path, ident):
    # Checking only existence would leave old sessions valid after replacement.
    der = _read_key(path)
    return bool(der) and fingerprint(der) == ident


def accept(folder, sock):
    # A fresh trust store for each handshake picks up file changes without a restart.
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(Path(folder) / "host.pem")
    context.verify_mode = ssl.CERT_REQUIRED
    pins = {}
    for path, der in _certificates(folder):
        try:
            context.load_verify_locations(cadata=der)
        except ssl.SSLError:
            continue
        pins[fingerprint(der)] = path
    sock.settimeout(10)
    secure = context.wrap_socket(sock, server_side=True)
    ident = fingerprint(secure.getpeercert(binary_form=True))
    # A certificate issued by a registered key must never inherit its access.
    path = pins.get(ident)
    if path is None or not still_authorized(path, ident):
        secure.close()
        raise ssl.SSLError("未授权的手机证书")
    return secure, ident, path
