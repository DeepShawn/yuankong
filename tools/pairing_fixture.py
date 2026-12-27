"""Ephemeral, pre-approved test phones in a new, loopback-only fixture."""
import hashlib
import hmac
import json
from pathlib import Path
import secrets
import sys


def seed(config_dir, *clients):
    folder = Path(config_dir)
    if json.loads((folder / 'agent.json').read_text(encoding='utf-8')).get('bind') != '127.0.0.1':
        raise ValueError("Use an isolated loopback test receiver")
    key = "lc2-" + secrets.token_hex(32)
    with (folder / 'paired.json').open('x', encoding='utf-8') as f:
        json.dump({cid: dict(approved=True, token=key) for cid in clients}, f)
    return key


def verify_pair(call, cid, key):
    hello = dict(pairing=2, client_id=cid, resume=True)
    challenge = call("hello", **hello)
    if challenge.get("ok") is not False or challenge.get('ecode') != 401 or 'token' in challenge:
        raise AssertionError("Expected a challenge without authentication or key disclosure")
    proof = hmac.new(key.encode('ascii'), challenge['challenge'].encode('ascii'), hashlib.sha256).hexdigest()
    result = call("hello", proof=proof, **hello)
    if not result.get('ok') or 'token' in result or result.get('fresh') is not False:
        raise AssertionError("Confirmed test phone could not reconnect")


if __name__ == '__main__':
    print(seed(sys.argv[1], 'jvm-live', 'jvm-test-client', 'jvm-reconnect', 'jvm-ping', 'jvm-transfer', 'jvm-ps'))
