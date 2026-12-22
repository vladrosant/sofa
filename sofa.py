"""Sofa: a small, local-network mouse and keyboard controller for Windows and Linux."""

from __future__ import annotations

import ctypes
import ipaddress
import json
import os
import secrets
import socket
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import RLock as Lock, Thread, Event
import ssl, subprocess, tempfile, datetime
import socketserver
from urllib.parse import urlparse

ROOT = Path(__file__).resolve().parent
WEB = ROOT / "web"
STATE_DIR = Path(os.environ.get("USERPROFILE", str(Path.home()))) / "Desktop" / "Sofa" / "Runtime"
STATE_FILE = STATE_DIR / "session.json"
sys.path.insert(0, str(ROOT / "work" / "host-libs"))
LINUX = sys.platform.startswith("linux")
if LINUX:
    import sofa_linux as desktop
else:
    import pystray
    from PIL import Image, ImageDraw
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

PAIRING_PIN = ""
deadline = 0
paused = False
devices = {}
restart = False
shutdown = Event()
listeners = {}
profiles = {}
config = desktop.config if LINUX else ROOT / "work" / "allowed-network.txt"
allowed = config.read_text().strip() if config.exists() else ""
import sofa_identity as trust_store
fingerprint = ""
host_key = None
trusted = {}
announcement = None

CONTROL_KEY = secrets.token_urlsafe(32)
SESSIONS: dict[str, float] = {}
SESSION_LOCK = Lock()
PAIR_FAILURES: dict[str, tuple[int, float]] = {}
PAIR_LOCK = Lock()
USER32 = ctypes.WinDLL("user32", use_last_error=True) if hasattr(ctypes, "WinDLL") else None

INPUT_MOUSE, INPUT_KEYBOARD = 0, 1
MOUSE_MOVE, MOUSE_LEFTDOWN, MOUSE_LEFTUP = 0x0001, 0x0002, 0x0004
MOUSE_RIGHTDOWN, MOUSE_RIGHTUP, MOUSE_WHEEL = 0x0008, 0x0010, 0x0800
KEYEVENTF_KEYUP, KEYEVENTF_UNICODE = 0x0002, 0x0004


class MOUSEINPUT(ctypes.Structure):
    _fields_ = [("dx", ctypes.c_long), ("dy", ctypes.c_long), ("mouseData", ctypes.c_ulong),
                ("dwFlags", ctypes.c_ulong), ("time", ctypes.c_ulong), ("dwExtraInfo", ctypes.c_void_p)]


class KEYBDINPUT(ctypes.Structure):
    _fields_ = [("wVk", ctypes.c_ushort), ("wScan", ctypes.c_ushort), ("dwFlags", ctypes.c_ulong),
                ("time", ctypes.c_ulong), ("dwExtraInfo", ctypes.c_void_p)]


class INPUTUNION(ctypes.Union):
    _fields_ = [("mi", MOUSEINPUT), ("ki", KEYBDINPUT)]


class INPUT(ctypes.Structure):
    _anonymous_ = ("u",)
    _fields_ = [("type", ctypes.c_ulong), ("u", INPUTUNION)]


KEYS = {"Enter": 0x0D, "Backspace": 0x08, "Tab": 0x09, "Space": 0x20,
        "Escape": 0x1B, "Delete": 0x2E, "Home": 0x24, "End": 0x23,
        "ArrowUp": 0x26, "ArrowDown": 0x28, "ArrowLeft": 0x25, "ArrowRight": 0x27,
        "Shift": 0x10, "Control": 0x11, "Alt": 0x12}
KEYS.update({chr(c): c for c in range(ord("A"), ord("Z") + 1)})
KEYS.update({str(n): 0x30 + n for n in range(10)})
KEYS.update({f"F{n}": 0x6F + n for n in range(1, 13)})


def send(*inputs: INPUT) -> None:
    if not USER32:
        raise RuntimeError("Sofa's computer-control host currently requires Windows.")
    array = (INPUT * len(inputs))(*inputs)
    if USER32.SendInput(len(array), array, ctypes.sizeof(INPUT)) != len(array):
        raise OSError(ctypes.get_last_error(), "Windows did not accept the input event")


def mouse(dx: int = 0, dy: int = 0, flags: int = MOUSE_MOVE, data: int = 0) -> None:
    if LINUX:
        desktop.mouse(dx, dy, flags, ctypes.c_int32(data).value // 120)
        return
    send(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(dx, dy, data, flags, 0, None)))


def keypress(name: str) -> None:
    vk = KEYS.get(name)
    if vk is None:
        raise ValueError("That key is not available")
    if LINUX:
        desktop.key(name)
        return
    send(INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, 0, 0, None)),
         INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, KEYEVENTF_KEYUP, 0, None)))


def send_text(value: str) -> None:
    if len(value) > 350 or any(not (char.isprintable() or char in "\r\n\t") for char in value):
        raise ValueError("Text must be 350 characters or fewer")
    if LINUX:
        desktop.text(value)
        return
    events: list[INPUT] = []
    for char in value:
        encoded = char.encode("utf-16-le")
        for offset in range(0, len(encoded), 2):
            unit = int.from_bytes(encoded[offset:offset + 2], "little")
            events.append(INPUT(type=INPUT_KEYBOARD,
                                ki=KEYBDINPUT(0, unit, KEYEVENTF_UNICODE, 0, None)))
            events.append(INPUT(type=INPUT_KEYBOARD,
                                ki=KEYBDINPUT(0, unit, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP, 0, None)))
    if events:
        send(*events)


class SofaServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = False
    active = True
    tls = None
    def verify_request(self, request, client):
        return self.active and ipaddress.ip_address(client[0]) in self.subnet
    def process_request_thread(self, request, client):
        request.settimeout(8)
        request.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        try:
            if self.tls:
                request = self.tls.wrap_socket(request, server_side=True)
        except OSError:
            request.close()
            return
        super().process_request_thread(request, client)



class Handler(BaseHTTPRequestHandler):
    server_version = "Sofa/1.4"
    protocol_version = "HTTP/1.1"

    def log_message(self, _format: str, *_args: object) -> None:
        pass

    def reply(self, status: int, body: bytes, content_type: str) -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Content-Security-Policy", "default-src 'self'; style-src 'self'; script-src 'self'; connect-src 'self'; img-src 'self' data:")
        self.end_headers()
        self.wfile.write(body)

    def json_reply(self, status: int, value: dict[str, object]) -> None:
        self.reply(status, json.dumps(value).encode(), "application/json; charset=utf-8")

    def read_json(self) -> dict[str, object]:
        length = int(self.headers.get("Content-Length", "0"))
        if not 0 < length <= 4096 or self.headers.get("Transfer-Encoding"):
            raise ValueError("Request too large")
        body = json.loads(self.rfile.read(length))
        if not isinstance(body, dict):
            raise ValueError()
        return body

    def same_origin(self) -> bool:
        origin = self.headers.get("Origin")
        return origin is None or origin == "https://" + self.headers.get("Host", "")

    def local_control(self) -> bool:
        supplied = self.headers.get("Authorization", "")
        return self.client_address[0] == "127.0.0.1" and secrets.compare_digest(
            supplied, "Sofa-Control " + CONTROL_KEY)

    def do_GET(self) -> None:
        path = urlparse(self.path).path
        if path == "/api/status" and self.local_control():
            self.json_reply(200, {"running": True, "discovery":announcement is not None, "trusted":len(trusted)})
            return
        if path == "/":
            target, mime = WEB / "index.html", "text/html; charset=utf-8"
        elif path in ("/app.js", "/style.css"):
            target = WEB / path.lstrip("/")
            mime = "text/javascript; charset=utf-8" if path.endswith(".js") else "text/css; charset=utf-8"
        else:
            self.send_error(404)
            return
        try:
            self.reply(200, target.read_bytes(), mime)
        except OSError:
            self.send_error(404)

    def do_POST(self) -> None:
        if self.server.tls and not self.server.active:
            self.close_connection = True
            return
        if not self.same_origin():
            self.json_reply(403, {"error": "Request origin rejected"})
            return
        try:
            body = self.read_json()
        except (ValueError, RecursionError):
            self.close_connection = True
            self.json_reply(400, {"error": "Invalid request"})
            return

        if self.path == "/api/stop" and self.local_control():
            self.json_reply(200, {"ok": True})
            shutdown.set()
            wake.set()
            return

        if self.path == "/api/pairing" and self.local_control():
            self.json_reply(200, pairing())
            return
        if not self.server.tls or not self.server.active:
            self.json_reply(403, {"error":"Use the secure LAN address"})
            return
        if self.path == "/api/pair":
            global PAIRING_PIN
            peer = self.client_address[0]
            now = time.time()
            with PAIR_LOCK:
                failures, locked_until = PAIR_FAILURES.get(peer, (0, 0))
                if locked_until > now:
                    self.json_reply(429, {"error": "Too many incorrect PINs. Wait one minute and try again."})
                    return
                if paused or not PAIRING_PIN or time.monotonic() >= deadline:
                    self.json_reply(403, {"error":"Open Pair new device on the PC for a fresh PIN."})
                    return
                supplied = body.get("pin")
                if not isinstance(supplied,str) or not supplied.isascii() or not secrets.compare_digest(supplied, PAIRING_PIN):
                    failures += 1
                    PAIR_FAILURES[peer] = (0, now + 60) if failures >= 5 else (failures, 0)
                    self.json_reply(401, {"error": "That PIN is incorrect"})
                    return
                PAIR_FAILURES.pop(peer, None)
                PAIRING_PIN = ""
            token = secrets.token_urlsafe(32)
            identifier = trust_store.digest(token)
            remember = body.get("remember") is True
            with SESSION_LOCK:
                if remember:
                    name = str(body.get("name", "Android"))[:32]
                    name = "".join(c for c in name if c.isalnum() or c in " .-_") or "Android"
                    updated = {**trusted, identifier: name}
                    trust_store.save_phones(updated)
                    trusted.update(updated)
                else:
                    SESSIONS[identifier] = time.time() + 43200
                devices[identifier] = peer
            wake.set()
            self.json_reply(200, {"token":token, "remembered":remember})
            return

        auth = self.headers.get("Authorization", "")
        token = trust_store.digest(auth.removeprefix("Bearer ")) if auth.startswith("Bearer ") else ""
        with SESSION_LOCK:
            expires = token in trusted or SESSIONS.get(token, 0) > time.time()
            if expires:
                devices[token] = self.client_address[0]
        if not expires:
            self.json_reply(401, {"error": "Pair Sofa again to continue"})
            return

        try:
            if self.path == "/api/ping":
                self.json_reply(200, {"paused":paused})
                return
            if self.path == "/api/disconnect":
                revoke(token)
                wake.set()
            elif paused:
                self.json_reply(423, {"error":"Paused on PC"})
                return
            elif self.path == "/api/type":
                send_text(str(body.get("text", "")))
            elif self.path == "/api/move":
                dx, dy = int(body.get("dx", 0)), int(body.get("dy", 0))
                if abs(dx) > 600 or abs(dy) > 600:
                    raise ValueError("Movement out of range")
                mouse(dx, dy)
            elif self.path == "/api/click":
                button = body.get("button")
                if button == "left":
                    mouse(flags=MOUSE_LEFTDOWN); mouse(flags=MOUSE_LEFTUP)
                elif button == "right":
                    mouse(flags=MOUSE_RIGHTDOWN); mouse(flags=MOUSE_RIGHTUP)
                else:
                    raise ValueError("Unknown mouse button")
            elif self.path == "/api/scroll":
                amount = int(body.get("amount", 0))
                if abs(amount) > 3:
                    raise ValueError("Scroll out of range")
                if amount:
                    mouse(flags=MOUSE_WHEEL, data=ctypes.c_ulong(amount * 120).value)
            elif self.path == "/api/key":
                keypress(str(body.get("key", "")))
            else:
                self.json_reply(404, {"error": "Unknown action"})
                return
        except (ValueError, TypeError, OverflowError, OSError, RuntimeError) as error:
            self.json_reply(400, {"error": str(error)})
            return
        self.json_reply(200, {"ok": True})


def certificate(ip):
    global fingerprint
    key = host_key
    name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "Sofa")])
    now = datetime.datetime.now(datetime.timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name)
            .public_key(key.public_key()).serial_number(x509.random_serial_number())
            .not_valid_before(now-datetime.timedelta(days=1)).not_valid_after(now+datetime.timedelta(days=365))
            .add_extension(x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address(ip))]),False)
            .sign(key, hashes.SHA256()))
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    with tempfile.TemporaryDirectory() as temp:
        path = Path(temp)/"identity.pem"
        path.write_bytes(cert.public_bytes(serialization.Encoding.PEM)+key.private_bytes(
            serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.NoEncryption()))
        ctx.load_cert_chain(str(path))

    return ctx

def pairing():
    global PAIRING_PIN, deadline
    with PAIR_LOCK:
        if paused:
            return {"message":"Resume Sofa in the tray before pairing."}
        if not listeners:
            if LINUX:
                return {"message":"Select a trusted network in Sofa and wait for it to connect."}
            return {"message":"No enabled network. Right-click Sofa in the tray and allow your home network. Wait a few seconds and try again."}
        if not PAIRING_PIN or time.monotonic() >= deadline:
            PAIRING_PIN = f"{secrets.randbelow(1000000):06d}"
            deadline = time.monotonic()+300
        return {"message":f"Find Sofa-{fingerprint[:16]} on your phone\nAddress    https://{next(iter(listeners))}:8765\n\nCheck this code on your phone\n{fingerprint[:16]}\n\nPIN    {PAIRING_PIN}    (one use, {int(deadline-time.monotonic())} seconds left)\n\nOnly pair when both codes match."}

def discover():
    if LINUX:
        return desktop.networks()
    cmd = """$ErrorActionPreference='Stop'
    Get-NetConnectionProfile | ForEach-Object {
        $p=$_
        Get-NetIPAddress -InterfaceIndex $p.InterfaceIndex -AddressFamily IPv4 -ErrorAction SilentlyContinue | ForEach-Object {
            "$($_.IPAddress)/$($_.PrefixLength) $($p.InstanceID) $($p.NetworkCategory)"
        }
    }"""
    data = subprocess.check_output(["powershell.exe","-NoProfile","-Command",cmd],
            timeout=12,creationflags=subprocess.CREATE_NO_WINDOW,text=True)
    result = {}
    for line in data.splitlines():
        cidr, ident, category = line.split()
        addr = ipaddress.ip_interface(cidr)
        if any(addr.network.subnet_of(ipaddress.ip_network(n)) for n in ("10.0.0.0/8","172.16.0.0/12","192.168.0.0/16")):
            result[str(addr.ip)] = (ident,category,addr.network)
    return result

def serve(ip, subnet, tls=None):
    srv = SofaServer((ip,8765),Handler)
    srv.subnet, srv.tls = subnet,tls
    Thread(target=srv.serve_forever,daemon=True).start()
    return srv

def revoke(token=None):
    with SESSION_LOCK:
        if token is None or token in trusted:
            updated = {} if token is None else {k:v for k,v in trusted.items() if k!=token}
            trust_store.save_phones(updated)
            trusted.clear()
            trusted.update(updated)
        if token is None:
            SESSIONS.clear()
            devices.clear()
        else:
            SESSIONS.pop(token,None)
            devices.pop(token,None)

def refresh():
    global profiles, PAIRING_PIN, announcement
    try:
        found = discover()
    except (OSError,ValueError,subprocess.SubprocessError):
        found = {}
    previous = profiles
    profiles = found
    chosen = next((ip for ip,(ident,cat,_) in found.items() if ident==allowed),None)
    if not chosen and not LINUX:
        chosen = next((ip for ip,(_,cat,_) in found.items() if cat=="Private"),None)
    for ip,srv in list(listeners.items()):
        if ip!=chosen or previous.get(ip)!=found.get(ip):
            srv.active=False
            listeners.pop(ip)
            if LINUX and allowed.startswith(desktop.session_prefix) and chosen is None:
                trust(allowed)(None, None)
                chosen = None
            PAIRING_PIN=""
            with SESSION_LOCK:
                SESSIONS.clear()
                devices.clear()
            if announcement:
                announcement.close()
                announcement = None
            srv.shutdown()
            srv.server_close()
    if chosen and not listeners:
        listeners[chosen]=serve(chosen,found[chosen][2],certificate(chosen))
    if chosen and listeners and not announcement:
        try:
            announcement = trust_store.Announcement(chosen, fingerprint)
        except Exception:
            import traceback
            traceback.print_exc()
    for token,expiry in list(SESSIONS.items()):
        if expiry<=time.time():
            revoke(token)

def dialog():
    USER32.MessageBoxW(None,pairing()["message"],"Sofa | Pair new device",0x40040)

def toggle(icon,item):
    global paused, PAIRING_PIN
    paused=not paused
    PAIRING_PIN=""

def quit_host(icon,item):
    global restart
    restart=str(item)=="Restart Sofa"
    shutdown.set()
    wake.set()

def trust(ident):
    def change(icon,item):
        global allowed
        allowed="" if allowed==ident else ident
        temporary = LINUX and allowed.startswith(desktop.session_prefix)
        config.write_text("" if temporary else allowed)
        wake.set()
    return change

def remove_device(token):
    def remove(icon,item):
        revoke(token)
    return remove

wake=Event()
Item=None if LINUX else pystray.MenuItem

def menu_items():
    yield Item("Pair new device",lambda: Thread(target=dialog,daemon=True).start(),default=True)
    yield Item("Resume control" if paused else "Pause control",toggle)
    for ip,(ident,cat,_) in profiles.items():
        if cat!="Private":
            yield Item(("Forget network " if allowed==ident else "Allow this network ")+ip,trust(ident))
    with SESSION_LOCK:
        phones = trusted.copy()
        peers = devices.copy()
    for token,name in phones.items():
        yield Item(f"Forget {name} ({token[:6]})",remove_device(token))
    for i,(token,ip) in enumerate(peers.items(),1):
        if token in phones:
            continue
        yield Item(f"Revoke device {i}  ({ip})",remove_device(token))
    yield Item("Revoke all devices",lambda: revoke(),enabled=bool(peers or phones))
    yield Item("Start with Windows",startup,checked=lambda item: startup_file.exists())
    yield Item("Restart Sofa",quit_host)
    yield Item("Exit Sofa",quit_host)

startup_file=Path(os.environ.get("APPDATA","."))/"Microsoft/Windows/Start Menu/Programs/Startup/Sofa.lnk"
def startup(icon,item):
    if startup_file.exists():
        startup_file.unlink()
    else:
        subprocess.Popen(["powershell.exe","-NoProfile","-ExecutionPolicy","Bypass","-File",
                          str(ROOT/"install-sofa.ps1"),"-InstallStartup"],creationflags=subprocess.CREATE_NO_WINDOW)

def main():
    if LINUX:
        return desktop.run(sys.modules[__name__])
    local=serve("127.0.0.1",ipaddress.ip_network("127.0.0.1/32"))
    global host_key, fingerprint, trusted
    host_key, fingerprint = trust_store.identity()
    trusted = trust_store.load_phones()
    STATE_DIR.mkdir(parents=True,exist_ok=True)
    tmp=STATE_FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(dict(pid=os.getpid(),controlKey=CONTROL_KEY,version="1.4")))
    tmp.replace(STATE_FILE)
    img=Image.new("RGB",(64,64),"#10110f")
    d=ImageDraw.Draw(img)
    d.rounded_rectangle((13,13,51,43),7,outline="#c5ee78",width=5)
    d.rounded_rectangle((6,27,58,48),5,fill="#c5ee78")
    d.rectangle((18,26,46,35),fill="#10110f")
    icon=pystray.Icon("Sofa",img,"Sofa | Checking network",pystray.Menu(menu_items))
    def run(icon):
        icon.visible=True
        while not shutdown.is_set():
            try:
                refresh()
                icon.title="Sofa | "+("Paused" if paused else next(iter(listeners),"Waiting for network approval"))
                icon.update_menu()
            except Exception:
                import traceback
                traceback.print_exc()
            wake.wait(8)
            wake.clear()
        if announcement:
            announcement.close()
        icon.stop()
    try:
        icon.run(run)
    finally:
        shutdown.set()
        local.shutdown()
        local.server_close()
        STATE_FILE.unlink(missing_ok=True)
    return 42 if restart else 0

if __name__=="__main__":
    sys.exit(main())

