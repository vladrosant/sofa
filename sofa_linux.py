"""Linux desktop controls. Run as the logged-in desktop user."""
import json
import ipaddress
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import threading
import sys
import fcntl

import gi
gi.require_version("Gtk", "3.0")
from gi.repository import Gio, GLib, Gtk, Gdk

config = Path(os.environ.get("XDG_CONFIG_HOME") or Path.home()/".config")/"sofa"/"network"
wayland = os.getenv("XDG_SESSION_TYPE") == "wayland" or (
    not os.getenv("XDG_SESSION_TYPE") and bool(os.getenv("WAYLAND_DISPLAY")))
portal = None
lock = threading.RLock()
aliases = dict(Backspace="BackSpace", Enter="Return", Space="space", ArrowLeft="Left",
               ArrowRight="Right", ArrowUp="Up", ArrowDown="Down", Control="Control_L",
               Shift="Shift_L", Alt="Alt_L")
private = tuple(map(ipaddress.ip_network, ("192.168.0.0/16","172.16.0.0/12","10.0.0.0/8")))


# A Linux interface name alone is not a network identity. Never persist it.
session_prefix = "once-" + secrets.token_hex(12) + "-"


def networks():
    result = {}
    managed = {}
    if shutil.which("nmcli"):
        try:
            data = subprocess.check_output(["nmcli", "-t", "-f", "UUID,DEVICE", "connection",
                                            "show", "--active"], text=True, timeout=4,
                                            stderr=subprocess.DEVNULL)
            for row in data.splitlines():
                uid, _, dev = row.partition(":")
                if uid and dev:
                    managed[dev] = uid
        except (OSError, subprocess.SubprocessError):
            pass
    interfaces = json.loads(subprocess.check_output(
        ["ip","-j","-4","addr","show","up","scope","global"], timeout=3))
    for item in interfaces:
        dev = item["ifname"]
        if dev == "lo" or dev.startswith(("docker", "br-", "veth")):
            continue
        for info in item.get("addr_info", []):
            address = ipaddress.ip_interface((info["local"], info["prefixlen"]))
            if any(address.network.subnet_of(block) for block in private):
                uid = managed.get(dev, f"{session_prefix}{item['ifindex']}-{address}")
                result[str(address.ip)] = (uid, dev, address.network)
    return result


class Portal:
    service = "org.freedesktop.portal.Desktop"
    path = "/org/freedesktop/portal/desktop"
    interface = "org.freedesktop.portal.RemoteDesktop"

    def __init__(self):
        self.bus = Gio.bus_get_sync(Gio.BusType.SESSION, None)
        self.session = None
        self.ready = False

    def call(self, method, signature, *args):
        try:
            return self.bus.call_sync(self.service, self.path, self.interface, method,
                GLib.Variant(signature, args), None, Gio.DBusCallFlags.NONE, 3000, None)
        except GLib.Error as error:
            raise RuntimeError(error.message) from error

    def request(self, method, signature, args, options):
        token = "sofa" + secrets.token_hex(12)
        options["handle_token"] = GLib.Variant("s",token)
        sender = self.bus.get_unique_name()[1:].replace(".", "_")
        handle = self.path + "/request/" + sender + "/" + token
        loop = GLib.MainLoop()
        response = []

        def receive(bus, name, path, iface, signal, params):
            response.extend(params.unpack())
            loop.quit()

        sub = self.bus.signal_subscribe(self.service, "org.freedesktop.portal.Request",
            "Response", handle, None, Gio.DBusSignalFlags.NONE, receive)
        try:
            self.call(method, signature, *args, options)
            if not response:
                loop.run()
        finally:
            self.bus.signal_unsubscribe(sub)
        if not response or response[0]:
            raise RuntimeError("Desktop control was declined or unavailable.")
        return response[1]

    def start(self):
        result = self.request("CreateSession","(a{sv})",(),{
            "session_handle_token":GLib.Variant("s","sofa"+secrets.token_hex(12))})
        self.session = result["session_handle"]
        self.bus.signal_subscribe(self.service,"org.freedesktop.portal.Session","Closed",
            self.session,None,Gio.DBusSignalFlags.NONE,self.closed)
        self.request("SelectDevices","(oa{sv})",(self.session,),{"types":GLib.Variant("u",3)})
        result = self.request("Start","(osa{sv})",(self.session,""),{})
        if result.get("devices",0) & 3 != 3:
            raise RuntimeError("Both keyboard and pointer access are required.")
        self.ready = True

    def closed(self,*args):
        self.ready = False

    def notify(self, method, signature, *args):
        if not self.ready:
            raise RuntimeError("Desktop access ended. Restart Sofa.")
        self.call("Notify"+method,"(oa{sv}"+signature+")",self.session,{},*args)


def xdo(*args, data=None):
    try:
        subprocess.run(["xdotool",*args],input=data,check=True,timeout=5)
    except subprocess.SubprocessError as error:
        raise RuntimeError("X11 input failed") from error


def mouse(dx,dy,flags,steps):
    with lock:
        if flags == 1:
            if portal:
                portal.notify("PointerMotion","dd",float(dx),float(dy))
            else:
                xdo("mousemove_relative","--",str(dx),str(dy))
        elif flags == 0x800:
            if portal:
                portal.notify("PointerAxisDiscrete","ui",0,-steps)
            else:
                xdo("click","--repeat",str(abs(steps)),"4" if steps>0 else "5")
        elif flags in (2,8):
            # The shared host calls down followed by up. Do the pair atomically here.
            if portal:
                for state in (1,0):
                    portal.notify("PointerButton","iu",272 if flags==2 else 273,state)
            else:
                xdo("click","1" if flags==2 else "3")


def stroke(sym):
    if not sym or sym == 0xffffff:
        raise ValueError("Unsupported key")
    for state in (1,0):
        portal.notify("KeyboardKeysym","iu",sym,state)


def key(name):
    with lock:
        symbol = aliases.get(name,name.lower() if len(name)==1 else name)
        if portal:
            stroke(Gdk.keyval_from_name(symbol))
        else:
            xdo("key",symbol)


def text(value):
    with lock:
        if not portal:
            xdo("type","--delay","0","--file","-",data=value.encode())
            return
        for char in value.replace("\r\n","\n"):
            if char in "\r\n\t":
                key("Tab" if char=="\t" else "Enter")
            else:
                stroke(Gdk.unicode_to_keyval(ord(char)))


def run(host):
    global portal
    if os.geteuid()==0:
        raise SystemExit("Start Sofa as your desktop user.")
    os.umask(0o077)
    config.parent.mkdir(parents=True, exist_ok=True)
    guard = (config.parent/"host.lock").open("a")
    try:
        fcntl.flock(guard,fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        raise SystemExit("Sofa is already running.")
    for tool in ("ip",) if wayland else ("ip","xdotool"):
        if not shutil.which(tool):
            raise SystemExit(f"Install {tool} to run Sofa.")
    if wayland:
        portal=Portal()
        try:
            portal.start()
        except RuntimeError as error:
            raise SystemExit(f"Wayland desktop access failed: {error}") from error
    host.host_key,host.fingerprint=host.trust_store.identity()
    host.trusted=host.trust_store.load_phones()
    win=Gtk.Window(title="Sofa")
    win.set_default_size(380,260)
    win.set_border_width(18)
    box=Gtk.Box(orientation=Gtk.Orientation.VERTICAL,spacing=10)
    win.add(box)
    status=Gtk.Label(label="Looking for network connections...")
    box.add(status)
    networks_box=Gtk.Box(orientation=Gtk.Orientation.VERTICAL,spacing=4)
    box.add(networks_box)

    def button(parent,label,callback):
        widget=Gtk.Button(label=label)
        widget.connect("clicked",callback)
        parent.add(widget)
        return widget

    def pair(_):
        popup=Gtk.MessageDialog(transient_for=win,modal=True,buttons=Gtk.ButtonsType.CLOSE,
                                text="Pair new device")
        popup.format_secondary_text(host.pairing()["message"])
        popup.run()
        popup.destroy()

    def toggle(widget):
        host.toggle(None,None)
        widget.set_label("Resume control" if host.paused else "Pause control")
        host.wake.set()

    pair_button=button(box,"Pair new device",pair)
    button(box,"Pause control",toggle)
    phones=Gtk.Box(orientation=Gtk.Orientation.VERTICAL,spacing=4)
    box.add(phones)
    button(box,"Revoke all devices",lambda _: (host.revoke(),host.wake.set()))
    button(box,"Exit Sofa",lambda _: win.destroy())
    win.connect("destroy",lambda _: Gtk.main_quit())
    win.show_all()

    def redraw(message):
        if host.shutdown.is_set():
            return False
        if portal and not portal.ready:
            host.paused=True
            message="Desktop access ended. Restart Sofa."
        status.set_text(message)
        pair_button.set_sensitive(bool(host.listeners) and not host.paused)
        for parent in (networks_box,phones):
            for child in parent.get_children():
                parent.remove(child)
        for ip,(uid,dev,_) in host.profiles.items():
            verb="Forget" if uid==host.allowed else "Allow"
            if uid.startswith(session_prefix) and uid != host.allowed:
                verb="Allow once"
            button(networks_box,f"{verb} network {dev} ({ip})",
                   lambda _,uid=uid:host.trust(uid)(None,None))
        with host.SESSION_LOCK:
            for token,name in host.trusted.items():
                button(phones,f"Forget {name} ({token[:6]})",
                       lambda _,t=token:(host.revoke(t),host.wake.set()))
        box.show_all()
        return False

    def update():
        while not host.shutdown.is_set():
            try:
                host.refresh()
                message=next(iter(host.listeners),"Select a trusted network below")
                if not host.profiles:
                    message="No local IPv4 network found"
                if host.paused:
                    message="Control paused"
            except Exception as error:
                message=str(error)
            GLib.idle_add(redraw,message)
            host.wake.wait(8)
            host.wake.clear()

    worker=threading.Thread(target=update,daemon=True)
    worker.start()
    try:
        Gtk.main()
    finally:
        host.paused=True
        host.shutdown.set()
        host.wake.set()
        worker.join(3)
        for server in list(host.listeners.values()):
            server.active=False
            server.shutdown()
            server.server_close()
        if host.announcement:
            host.announcement.close()
        guard.close()
    return 0
