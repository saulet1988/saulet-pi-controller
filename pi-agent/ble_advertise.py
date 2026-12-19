#!/usr/bin/env python3
"""
Saulet Pi Controller - señal Bluetooth (BLE) para que la app encuentre la Pi.

Anuncia por Bluetooth Low Energy:
  - nombre: el hostname de la Pi
  - datos de fabricante 0xFFFF (uso privado):
      b"SP" | versión (1 byte) | puerto (2 bytes) | IP local (4) | IP Tailscale (4)
Nunca anuncia el token. Las IPs se revisan cada minuto y el anuncio se
renueva si cambian.

Necesita BlueZ y los paquetes python3-dbus y python3-gi (el instalador los pone).
Se ejecuta como root desde el servicio saulet-pi-ble.
"""

import ipaddress
import json
import os
import socket
import subprocess
import sys

try:
    import dbus
    import dbus.mainloop.glib
    import dbus.service
    from gi.repository import GLib
except ImportError:
    sys.exit("Faltan python3-dbus y python3-gi: sudo apt install python3-dbus python3-gi")

CONFIG_PATH = os.environ.get("SAULET_PI_CONFIG", "/opt/saulet-pi/config.json")
BLUEZ = "org.bluez"
AD_MANAGER = "org.bluez.LEAdvertisingManager1"
AD_IFACE = "org.bluez.LEAdvertisement1"
PROPS = "org.freedesktop.DBus.Properties"
OBJ_MANAGER = "org.freedesktop.DBus.ObjectManager"
COMPANY_ID = 0xFFFF
FORMAT_VERSION = 1
TAILSCALE_NET = ipaddress.ip_network("100.64.0.0/10")


def read_port():
    try:
        with open(CONFIG_PATH, encoding="utf-8") as f:
            return int(json.load(f).get("port", 8765))
    except Exception:
        return 8765


def current_ips():
    lan, ts = "0.0.0.0", "0.0.0.0"
    try:
        out = subprocess.run(["hostname", "-I"], capture_output=True, text=True, timeout=3).stdout.split()
    except Exception:
        out = []
    for ip in out:
        try:
            a = ipaddress.ip_address(ip)
        except ValueError:
            continue
        if a.version != 4 or a.is_loopback:
            continue
        if a in TAILSCALE_NET:
            ts = ip if ts == "0.0.0.0" else ts
        elif lan == "0.0.0.0":
            lan = ip
    return lan, ts


def payload(port, lan, ts):
    data = b"SP" + bytes([FORMAT_VERSION]) + port.to_bytes(2, "big")
    data += ipaddress.ip_address(lan).packed + ipaddress.ip_address(ts).packed
    return data


class Advertisement(dbus.service.Object):
    def __init__(self, bus, index, name, data):
        self.path = f"/org/bluez/saulet/advertisement{index}"
        self.name = name
        self.data = data
        dbus.service.Object.__init__(self, bus, self.path)

    def properties(self):
        return {
            "Type": "peripheral",
            "LocalName": dbus.String(self.name),
            "ManufacturerData": dbus.Dictionary(
                {dbus.UInt16(COMPANY_ID): dbus.Array([dbus.Byte(b) for b in self.data], signature="y")},
                signature="qv",
            ),
        }

    @dbus.service.method(PROPS, in_signature="s", out_signature="a{sv}")
    def GetAll(self, interface):
        if interface != AD_IFACE:
            raise dbus.exceptions.DBusException("org.freedesktop.DBus.Error.InvalidArgs", "Interfaz desconocida")
        return self.properties()

    @dbus.service.method(AD_IFACE, in_signature="", out_signature="")
    def Release(self):
        pass


class Advertiser:
    def __init__(self):
        dbus.mainloop.glib.DBusGMainLoop(set_as_default=True)
        self.bus = dbus.SystemBus()
        self.adapter_path = self.find_adapter()
        if not self.adapter_path:
            sys.exit("No hay adaptador Bluetooth con anuncios BLE (¿Bluetooth desactivado?)")
        adapter_props = dbus.Interface(self.bus.get_object(BLUEZ, self.adapter_path), PROPS)
        adapter_props.Set("org.bluez.Adapter1", "Powered", dbus.Boolean(1))
        self.manager = dbus.Interface(self.bus.get_object(BLUEZ, self.adapter_path), AD_MANAGER)
        self.ad = None
        self.index = 0
        self.last = None
        # Un anuncio BLE tiene 31 bytes: el nombre va recortado (la app pide el resto por red).
        self.name = socket.gethostname()[:9]

    def find_adapter(self):
        om = dbus.Interface(self.bus.get_object(BLUEZ, "/"), OBJ_MANAGER)
        for path, ifaces in om.GetManagedObjects().items():
            if AD_MANAGER in ifaces:
                return path
        return None

    def refresh(self):
        port = read_port()
        lan, ts = current_ips()
        key = (port, lan, ts)
        if key == self.last:
            return True
        if self.ad is not None:
            try:
                self.manager.UnregisterAdvertisement(self.ad.path)
            except dbus.exceptions.DBusException:
                pass
            self.ad.remove_from_connection()
        self.index += 1
        self.ad = Advertisement(self.bus, self.index, self.name, payload(port, lan, ts))
        self.manager.RegisterAdvertisement(
            self.ad.path, {},
            reply_handler=lambda: print(f"Anunciando por Bluetooth: {self.name} · local {lan} · Tailscale {ts}", flush=True),
            error_handler=lambda e: print(f"No se pudo anunciar por Bluetooth: {e}", flush=True),
        )
        self.last = key
        return True

    def run(self):
        self.refresh()
        GLib.timeout_add_seconds(60, self.refresh)
        GLib.MainLoop().run()


if __name__ == "__main__":
    Advertiser().run()
