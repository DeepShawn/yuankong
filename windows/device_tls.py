"""Mutual TLS with a local, explicit allowlist of phone certificates."""
import base64
import datetime
import hashlib
import os
from pathlib import Path
import re
import ssl
import secrets
import threading
import time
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


def key_path(folder, ident):
    if not re.fullmatch("[0-9a-f]{64}", ident):
        raise ValueError("需要 64 位手机证书 SHA-256 指纹")
    return Path(folder) / "authorized_keys" / (ident + ".der")


def authorize(folder, text):
    if len(text) > 8192:
        raise ValueError("手机证书过长")
    der = base64.b64decode(text.strip(), validate=True)
    cert = x509.load_der_x509_certificate(der)
    public = cert.public_key()
    if not isinstance(public, ec.EllipticCurvePublicKey) or not isinstance(public.curve, ec.SECP256R1):
        raise ValueError("需要手机导出的 P-256 公钥证书")
    cert.verify_directly_issued_by(cert)
    if not cert.not_valid_before_utc <= datetime.datetime.now(datetime.timezone.utc) < cert.not_valid_after_utc:
        raise ValueError("手机证书已过期或尚未生效，请检查时间")
    ident = fingerprint(der)
    path = key_path(folder, ident)
    path.parent.mkdir(exist_ok=True, mode=0o700)
    if not path.exists():
        with path.open("xb") as stream:
            stream.write(der)
    if path.read_bytes() != der:
        raise ValueError("已登记证书损坏，请先撤销")
    return ident


def authorized(folder):
    for path in sorted((Path(folder) / "authorized_keys").glob("*.der")):
        der = path.read_bytes()
        if fingerprint(der) == path.stem:
            yield path.stem, der


def accept(folder, sock):
    # Fresh trust store and session keys for each handshake, including after revocation.
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(Path(folder) / "host.pem")
    context.verify_mode = ssl.CERT_REQUIRED
    pins = dict(authorized(folder))
    for der in pins.values():
        context.load_verify_locations(cadata=der)
    sock.settimeout(10)
    secure = context.wrap_socket(sock, server_side=True)
    ident = fingerprint(secure.getpeercert(binary_form=True))
    # A certificate issued by a registered key must never inherit its access.
    if ident not in pins or not key_path(folder, ident).is_file():
        secure.close()
        raise ssl.SSLError("未授权的手机证书")
    return secure, ident


# An invitation is issued only by a local user. The one-shot TLS connection
# cannot dispatch RPCs. All subsequent connections still require client TLS.
_invite_lock = threading.Lock()
_failed = (None, 0)


def invitation(folder):
    try:
        path = Path(folder) / "pairing.code"
        with path.open("rb") as stream:
            data = stream.read(96)
        match = re.fullmatch(rb"(\d+) (\d+) ([0-9]{8})", data)
        if match and int(match[1]) == os.getpid() and 0 < int(match[2]) - time.time() <= 120:
            return data
    except OSError:
        pass
    return None


def redeem(folder, offer, code, certificate):
    global _failed
    path = Path(folder) / "pairing.code"
    with _invite_lock:
        if not offer or invitation(folder) != offer:
            return None
        current = (path, fingerprint(offer))
        failures = _failed[1] if _failed[0] == current else 0
        if failures >= 5:
            return None
        if not secrets.compare_digest(offer.split()[-1], code):
            _failed = (current, failures + 1)
            if failures + 1 == 5:
                path.unlink(missing_ok=True)
            return None
        # Consume before granting access, including when the certificate is invalid.
        path.unlink()
        _failed = (None, 0)
        return authorize(folder, certificate)


def enroll(folder, sock):
    offer = invitation(folder)
    if offer is None:
        return
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(Path(folder) / "host.pem")
    with context.wrap_socket(sock, server_side=True) as secure:
        with secure.makefile("rb") as stream:
            line = stream.readline(8203)
        request = re.fullmatch(rb"([0-9]{8}) ([A-Za-z0-9+/=]{1,8192})\n", line)
        if not request:
            return
        try:
            ident = redeem(folder, offer, request[1], request[2])
        except (ValueError, OSError, InvalidSignature, UnsupportedAlgorithm):
            ident = None
        secure.sendall((ident or "denied").encode("ascii") + b"\n")
