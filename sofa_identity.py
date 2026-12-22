"""Per-user identity and local service publication."""
import ctypes as c
from ctypes import wintypes
from pathlib import Path
import socket
import sys
import os
import hashlib
import json
import logging

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT / "work" / "discovery-libs"))
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives import serialization as ser
from zeroconf import ServiceInfo, Zeroconf, IPVersion

directory = ROOT / "work" / "identity"
if sys.platform.startswith("linux"):
    directory = Path(os.environ.get("XDG_DATA_HOME") or Path.home()/".local/share") / "sofa"
    directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    if directory.stat().st_uid != os.getuid() or directory.is_symlink():
        raise PermissionError("Invalid Sofa data directory")
    directory.chmod(0o700)
else:
    directory.mkdir(parents=True, exist_ok=True)
registry = directory / "phones.dat"
service = "_sofa-pc._tcp.local."

class Blob(c.Structure):
    _fields_ = [("size", wintypes.DWORD), ("data", c.c_void_p)]

def protect(data, decrypt=False):
    if sys.platform.startswith("linux"):
        return data  # protected by owner-only directory and file permissions
    crypt = c.WinDLL("crypt32", use_last_error=True)
    fn = crypt.CryptUnprotectData if decrypt else crypt.CryptProtectData
    buf = c.create_string_buffer(data)
    src, dst = Blob(len(data), c.addressof(buf)), Blob()
    if not fn(c.byref(src), None, None, None, None, 1, c.byref(dst)):
        raise c.WinError(c.get_last_error())
    try:
        return c.string_at(dst.data, dst.size)
    finally:
        c.windll.kernel32.LocalFree(c.c_void_p(dst.data))

def save(path, data):
    tmp = path.with_suffix(".tmp")
    with os.fdopen(os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "wb") as stream:
        stream.write(protect(data))
    os.replace(tmp, path)

def identity():
    path = directory / "pc.dat"
    if not path.exists():
        key = ec.generate_private_key(ec.SECP256R1())
        save(path, key.private_bytes(ser.Encoding.DER, ser.PrivateFormat.PKCS8, ser.NoEncryption()))
    key = ser.load_der_private_key(protect(path.read_bytes(), True), None)
    public = key.public_key().public_bytes(ser.Encoding.DER, ser.PublicFormat.SubjectPublicKeyInfo)
    return key, hashlib.sha256(public).hexdigest().upper()

def load_phones():
    return json.loads(protect(registry.read_bytes(), True)) if registry.exists() else {}

def save_phones(phones):
    save(registry, json.dumps(phones).encode())

def digest(token):
    return hashlib.sha256(token.encode()).hexdigest()

class Announcement:
    def __init__(self, ip, code):
        self.zc = Zeroconf(interfaces=[ip], ip_version=IPVersion.V4Only)
        name = "Sofa-" + code[:16]
        self.info = ServiceInfo(service, name+"."+service, addresses=[socket.inet_aton(ip)],
                                port=8765, server=name+".local.")
        try:
            self.zc.register_service(self.info)
        except Exception:
            self.zc.close()
            raise

    def close(self):
        try:
            self.zc.unregister_service(self.info)
        finally:
            self.zc.close()

