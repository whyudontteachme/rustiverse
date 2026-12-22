#!/usr/bin/env python3
"""Generate a Rustiverse supporter code (owner-only tool).

A supporter code is an offline, Ed25519-signed token the app verifies
locally against the production public key baked into it. There is no
Rustiverse account or server involved.

Code format (fixed):
  payload P = 8 bytes: [0x01, tier, serial(6 random bytes)]
              tier 1 = supporter (max 8 accounts)
              tier 2 = unlimited
  signature = Ed25519(P), 64 bytes
  code bytes = P + signature (72 bytes), Crockford base32
               (alphabet 0123456789ABCDEFGHJKMNPQRSTVWXYZ, no padding),
               prefixed "RVS1-", grouped in 4s separated by "-".

The private key is read, in order, from:
  1. --key PATH
  2. the RUSTIVERSE_SUPPORTER_PRIVATE_KEY environment variable (a path)
  3. .supporter-private-key in the repo root (next to tools/)
It must be a PEM PKCS#8 Ed25519 private key, e.g. created with:
  openssl genpkey -algorithm ed25519 -out .supporter-private-key
Keep that file secret and out of git (it is in .gitignore).

Usage:
  python3 tools/make_supporter_code.py supporter
  python3 tools/make_supporter_code.py unlimited
  python3 tools/make_supporter_code.py supporter --serial A1B2C3D4E5F6
  python3 tools/make_supporter_code.py --pubkey   # print public key hex

Every generated code is recorded (serial + tier + timestamp only, never
the full code) as one JSON line in .supporter-codes.log in the repo root
(also gitignored), so serials stay unique. Use --log FILE to record
elsewhere, or --no-log to skip recording (and the uniqueness check).

Standard library only. Ed25519 signing is a small pure-Python
implementation following RFC 8032.
"""

import argparse
import base64
import hashlib
import json
import os
import secrets
import sys
from datetime import datetime, timezone
from pathlib import Path

TIERS = {"supporter": 1, "unlimited": 2}
ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"  # Crockford base32
REPO_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_KEY = REPO_ROOT / ".supporter-private-key"
DEFAULT_LOG = REPO_ROOT / ".supporter-codes.log"
ENV_KEY = "RUSTIVERSE_SUPPORTER_PRIVATE_KEY"


# ---------------------------------------------------------------- Ed25519
# Pure-Python Ed25519 (RFC 8032), extended twisted-Edwards coordinates.

_Q = 2**255 - 19
_L = 2**252 + 27742317777372353535851937790883648493
_D = (-121665 * pow(121666, _Q - 2, _Q)) % _Q
_D2 = (2 * _D) % _Q
_I = pow(2, (_Q - 1) // 4, _Q)


def _xrecover(y):
    xx = (y * y - 1) * pow(_D * y * y + 1, _Q - 2, _Q) % _Q
    x = pow(xx, (_Q + 3) // 8, _Q)
    if (x * x - xx) % _Q != 0:
        x = (x * _I) % _Q
    if x % 2 != 0:
        x = _Q - x
    return x


_BY = (4 * pow(5, _Q - 2, _Q)) % _Q
_BX = _xrecover(_BY)
_B = (_BX, _BY, 1, (_BX * _BY) % _Q)  # base point, extended (X, Y, Z, T)
_IDENTITY = (0, 1, 1, 0)


def _point_add(p, q):
    x1, y1, z1, t1 = p
    x2, y2, z2, t2 = q
    a = ((y1 - x1) * (y2 - x2)) % _Q
    b = ((y1 + x1) * (y2 + x2)) % _Q
    c = (_D2 * t1 * t2) % _Q
    d = (2 * z1 * z2) % _Q
    e, f, g, h = (b - a) % _Q, (d - c) % _Q, (d + c) % _Q, (b + a) % _Q
    return ((e * f) % _Q, (g * h) % _Q, (f * g) % _Q, (e * h) % _Q)


def _scalarmult(point, scalar):
    result = _IDENTITY
    addend = point
    while scalar > 0:
        if scalar & 1:
            result = _point_add(result, addend)
        addend = _point_add(addend, addend)
        scalar >>= 1
    return result


def _encode_point(point):
    x, y, z, _t = point
    zinv = pow(z, _Q - 2, _Q)
    ax, ay = (x * zinv) % _Q, (y * zinv) % _Q
    bits = [(ay >> i) & 1 for i in range(255)] + [ax & 1]
    return bytes(
        sum(bits[i * 8 + j] << j for j in range(8)) for i in range(32)
    )


def _secret_expand(seed):
    """Return (clamped scalar a, nonce prefix, public key bytes)."""
    h = hashlib.sha512(seed).digest()
    a = int.from_bytes(h[:32], "little")
    a &= (1 << 254) - 8
    a |= 1 << 254
    public = _encode_point(_scalarmult(_B, a))
    return a, h[32:], public


def ed25519_public_key(seed):
    if len(seed) != 32:
        raise ValueError("Ed25519 seed must be 32 bytes")
    return _secret_expand(seed)[2]


def ed25519_sign(seed, message):
    if len(seed) != 32:
        raise ValueError("Ed25519 seed must be 32 bytes")
    a, prefix, public = _secret_expand(seed)
    r = int.from_bytes(hashlib.sha512(prefix + message).digest(), "little") % _L
    r_enc = _encode_point(_scalarmult(_B, r))
    k = int.from_bytes(
        hashlib.sha512(r_enc + public + message).digest(), "little"
    ) % _L
    s = (r + k * a) % _L
    return r_enc + s.to_bytes(32, "little")


# ------------------------------------------------------- private key input

def _read_tlv(data, offset):
    """Read one DER TLV; return (tag, value_bytes, next_offset)."""
    if offset + 2 > len(data):
        raise ValueError("truncated DER")
    tag = data[offset]
    first_len = data[offset + 1]
    offset += 2
    if first_len & 0x80:
        n = first_len & 0x7F
        if n == 0 or n > 4 or offset + n > len(data):
            raise ValueError("unsupported DER length")
        length = int.from_bytes(data[offset:offset + n], "big")
        offset += n
    else:
        length = first_len
    if offset + length > len(data):
        raise ValueError("truncated DER value")
    return tag, data[offset:offset + length], offset + length


def seed_from_pkcs8_pem(pem_text):
    """Extract the 32-byte Ed25519 seed from a PEM PKCS#8 private key."""
    lines = [
        line.strip()
        for line in pem_text.splitlines()
        if line.strip() and not line.startswith("-----")
    ]
    try:
        der = base64.b64decode("".join(lines), validate=True)
    except Exception as exc:
        raise ValueError("key file is not valid PEM/base64") from exc
    # PrivateKeyInfo ::= SEQUENCE { version, algorithm, privateKey OCTET STRING }
    tag, body, _ = _read_tlv(der, 0)
    if tag != 0x30:
        raise ValueError("key is not a PKCS#8 structure")
    _tag, _version, off = _read_tlv(body, 0)
    tag, alg, off = _read_tlv(body, off)
    if tag != 0x30:
        raise ValueError("key is not a PKCS#8 structure")
    tag, oid, _ = _read_tlv(alg, 0)
    # OID 1.3.101.112 (Ed25519) encodes as 2b 65 70.
    if tag != 0x06 or oid != bytes([0x2B, 0x65, 0x70]):
        raise ValueError("key is not an Ed25519 key (OID 1.3.101.112)")
    tag, private_key, _ = _read_tlv(body, off)
    if tag != 0x04:
        raise ValueError("key is not a PKCS#8 structure")
    # CurvePrivateKey ::= OCTET STRING wrapping the 32-byte seed.
    tag, seed, _ = _read_tlv(private_key, 0)
    if tag != 0x04 or len(seed) != 32:
        raise ValueError("Ed25519 seed inside the key is not 32 bytes")
    return seed


def load_seed(key_path):
    path = Path(key_path).expanduser()
    if not path.is_file():
        raise SystemExit(
            "error: supporter private key not found: %s\n"
            "Generate the production key once with:\n"
            "  openssl genpkey -algorithm ed25519 -out %s\n"
            "  chmod 600 %s\n"
            "or point --key / $%s at an existing PEM PKCS#8 Ed25519 key.\n"
            "Keep the private key secret; never commit it."
            % (path, DEFAULT_KEY, DEFAULT_KEY, ENV_KEY)
        )
    try:
        return seed_from_pkcs8_pem(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as exc:
        raise SystemExit("error: cannot read private key %s: %s" % (path, exc))


# ------------------------------------------------------------ code format

def crockford_base32(data):
    """Crockford base32, no padding; final partial group is zero-padded
    on the right (72 bytes -> 116 characters)."""
    bits = 0
    nbits = 0
    out = []
    for byte in data:
        bits = (bits << 8) | byte
        nbits += 8
        while nbits >= 5:
            nbits -= 5
            out.append(ALPHABET[(bits >> nbits) & 0x1F])
        bits &= (1 << nbits) - 1
    if nbits:
        out.append(ALPHABET[(bits << (5 - nbits)) & 0x1F])
    return "".join(out)


def make_code(seed, tier_name, serial):
    payload = bytes([0x01, TIERS[tier_name]]) + serial
    encoded = crockford_base32(payload + ed25519_sign(seed, payload))
    groups = [encoded[i:i + 4] for i in range(0, len(encoded), 4)]
    return "RVS1-" + "-".join(groups)


# ------------------------------------------------------------------- log

def logged_serials(log_path):
    serials = set()
    try:
        with open(log_path, encoding="utf-8") as handle:
            for line in handle:
                line = line.strip()
                if not line:
                    continue
                try:
                    serials.add(json.loads(line)["serial"].upper())
                except (ValueError, KeyError, AttributeError):
                    continue  # ignore hand-edited / foreign lines
    except FileNotFoundError:
        pass
    return serials


def append_log(log_path, serial_hex, tier_name):
    record = {
        "serial": serial_hex,
        "tier": tier_name,
        "created_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
    }
    with open(log_path, "a", encoding="utf-8") as handle:
        handle.write(json.dumps(record) + "\n")


# ------------------------------------------------------------------- CLI

def main(argv=None):
    parser = argparse.ArgumentParser(
        description="Generate a Rustiverse supporter code (owner only)."
    )
    parser.add_argument(
        "tier", nargs="?", choices=sorted(TIERS),
        help="supporter (max 8 accounts) or unlimited",
    )
    parser.add_argument(
        "--serial", metavar="HEX12",
        help="6-byte serial as 12 hex characters (default: random, unique)",
    )
    parser.add_argument(
        "--key", metavar="PATH",
        help="PEM PKCS#8 Ed25519 private key "
             "(default: $%s or %s)" % (ENV_KEY, DEFAULT_KEY),
    )
    parser.add_argument(
        "--log", metavar="FILE",
        help="append {serial,tier,created_at} JSON line here "
             "(default: %s)" % DEFAULT_LOG,
    )
    parser.add_argument(
        "--no-log", action="store_true",
        help="do not record the code or check serial uniqueness",
    )
    parser.add_argument(
        "--pubkey", action="store_true",
        help="print the public key hex for the private key and exit",
    )
    args = parser.parse_args(argv)

    key_path = args.key or os.environ.get(ENV_KEY) or str(DEFAULT_KEY)
    seed = load_seed(key_path)

    if args.pubkey:
        print(ed25519_public_key(seed).hex())
        return 0

    if not args.tier:
        parser.error("tier is required (supporter|unlimited), or use --pubkey")

    log_path = None if args.no_log else Path(args.log or DEFAULT_LOG)
    known = logged_serials(log_path) if log_path else set()

    if args.serial:
        try:
            serial = bytes.fromhex(args.serial)
        except ValueError:
            parser.error("--serial must be 12 hex characters (6 bytes)")
        if len(serial) != 6:
            parser.error("--serial must be 12 hex characters (6 bytes)")
        if serial.hex().upper() in known:
            raise SystemExit(
                "error: serial %s is already in %s; refusing to reuse it "
                "(use --no-log to override)" % (serial.hex().upper(), log_path)
            )
    else:
        while True:
            serial = secrets.token_bytes(6)
            if serial.hex().upper() not in known:
                break

    code = make_code(seed, args.tier, serial)
    if log_path:
        try:
            append_log(log_path, serial.hex().upper(), args.tier)
        except OSError as exc:
            raise SystemExit(
                "error: code generated but logging to %s failed: %s\n"
                "The code was NOT printed; fix the log path and retry."
                % (log_path, exc)
            )
    print(code)
    print(
        "serial %s tier %s%s"
        % (serial.hex().upper(), args.tier,
           (" logged to %s" % log_path) if log_path else " (not logged)"),
        file=sys.stderr,
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
