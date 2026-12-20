#!/usr/bin/env python3
"""
Saulet Pi Controller - agente ligero para Raspberry Pi.

Solo usa la biblioteca estándar de Python 3, así que funciona igual en una
Pi 400 que en una Pi 3 A+ con 512 MB. Expone una API HTTP con token:

  GET    /api/ping                      -> comprobar conexión (sin token)
  GET    /api/status                    -> CPU, temperatura, RAM, disco, red...
  GET    /api/actions                   -> lista de acciones configuradas
  POST   /api/actions/<id>              -> ejecutar una acción
  GET    /api/files?path=<ruta>         -> listar una carpeta
  GET    /api/files/download?path=<r>   -> descargar un archivo
  PUT    /api/files/upload?path=<carpeta>&name=<nombre>  -> subir (cuerpo = bytes)
  POST   /api/files/mkdir?path=<carpeta>&name=<nombre>   -> crear carpeta
  DELETE /api/files?path=<ruta>         -> borrar un archivo o carpeta vacía
  POST   /api/pair?code=<6 cifras>      -> emparejar: devuelve el token (sin token)

Además responde por UDP (puerto 8766) a las búsquedas de la app en la red local.

Solo ejecuta las acciones escritas en config.json: nunca comandos libres.
Acepta conexiones de Tailscale (100.64.0.0/10), de la propia Pi y, si
"allow_lan" está activo, de la red local de casa.
"""

import hmac
import ipaddress
import json
import os
import platform
import shutil
import socket
import subprocess
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, quote, unquote, urlparse

VERSION = "1.1.0"
CONFIG_PATH = os.environ.get(
    "SAULET_PI_CONFIG",
    os.path.join(os.path.dirname(os.path.abspath(__file__)), "config.json"),
)
CHUNK = 64 * 1024
LAN_NETWORKS = ["10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "fe80::/10", "fc00::/7"]
TAILSCALE_NET = ipaddress.ip_network("100.64.0.0/10")
DISCOVER_MAGIC = b"SAULET_DISCOVER?"

DEFAULT_CONFIG = {
    "name": "",
    "port": 8765,
    "bind": "0.0.0.0",
    "token": "",
    "allowed_networks": ["100.64.0.0/10", "fd7a:115c:a1e0::/48", "127.0.0.0/8", "::1/128"],
    "allow_lan": True,
    "discovery": True,
    "discovery_port": 8766,
    "pair_code": "",
    "files_root": "/home/pi",
    "max_upload_mb": 2048,
    "services": [],
    "actions": [],
}


# --------------------------------------------------------------------------
# Configuración
# --------------------------------------------------------------------------

def load_config(path=CONFIG_PATH):
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
    except FileNotFoundError:
        sys.exit(f"ERROR: no existe {path}. Vuelve a ejecutar: sudo ./install.sh")
    except PermissionError:
        sys.exit(f"ERROR: este usuario no puede leer {path}. Vuelve a ejecutar: sudo ./install.sh")
    except ValueError as e:
        sys.exit(f"ERROR: {path} tiene un fallo de formato ({e}). Revisa comas y comillas.")
    cfg = dict(DEFAULT_CONFIG)
    cfg.update(data)
    if not cfg.get("token") or len(cfg["token"]) < 16:
        sys.exit("config.json: 'token' falta o es demasiado corto (mínimo 16 caracteres).")
    nets = list(cfg["allowed_networks"])
    if cfg.get("allow_lan"):
        nets += LAN_NETWORKS
    cfg["_networks"] = [ipaddress.ip_network(n, strict=False) for n in nets]
    cfg["_root"] = os.path.realpath(os.path.expanduser(cfg["files_root"]))
    cfg["_actions"] = {a["id"]: a for a in cfg.get("actions", []) if "id" in a and "command" in a}
    return cfg


# --------------------------------------------------------------------------
# Estado del sistema (lectura directa de /proc y /sys, sin psutil)
# --------------------------------------------------------------------------

def _read(path, default=""):
    try:
        with open(path, "r", encoding="utf-8", errors="replace") as f:
            return f.read()
    except OSError:
        return default


class CpuSampler:
    """Calcula el % de CPU en segundo plano cada 2 s."""

    def __init__(self):
        self.percent = 0.0
        self.per_core = []
        self._prev = self._snapshot()
        t = threading.Thread(target=self._loop, daemon=True)
        t.start()

    @staticmethod
    def _snapshot():
        rows = {}
        for line in _read("/proc/stat").splitlines():
            if line.startswith("cpu"):
                parts = line.split()
                vals = [int(x) for x in parts[1:]]
                idle = vals[3] + (vals[4] if len(vals) > 4 else 0)
                rows[parts[0]] = (sum(vals), idle)
        return rows

    def _loop(self):
        while True:
            time.sleep(2)
            cur = self._snapshot()
            res = {}
            for k, (tot, idle) in cur.items():
                if k in self._prev:
                    dt = tot - self._prev[k][0]
                    di = idle - self._prev[k][1]
                    res[k] = round(100.0 * (dt - di) / dt, 1) if dt > 0 else 0.0
            self._prev = cur
            self.percent = res.get("cpu", 0.0)
            self.per_core = [res[k] for k in sorted(res) if k != "cpu"]


def meminfo():
    info = {}
    for line in _read("/proc/meminfo").splitlines():
        if ":" in line:
            k, v = line.split(":", 1)
            try:
                info[k] = int(v.split()[0]) * 1024
            except (ValueError, IndexError):
                pass
    total = info.get("MemTotal", 0)
    avail = info.get("MemAvailable", info.get("MemFree", 0))
    swap_t = info.get("SwapTotal", 0)
    swap_f = info.get("SwapFree", 0)
    return {
        "total": total,
        "used": total - avail,
        "percent": round(100.0 * (total - avail) / total, 1) if total else 0.0,
        "swap_total": swap_t,
        "swap_used": swap_t - swap_f,
    }


def temperature():
    raw = _read("/sys/class/thermal/thermal_zone0/temp").strip()
    try:
        return round(int(raw) / 1000.0, 1)
    except ValueError:
        return None


def throttled():
    """Devuelve avisos de vcgencmd get_throttled (bajo voltaje, calor...)."""
    exe = shutil.which("vcgencmd")
    if not exe:
        return None
    try:
        out = subprocess.run([exe, "get_throttled"], capture_output=True, text=True, timeout=3).stdout
        value = int(out.strip().split("=")[1], 16)
    except Exception:
        return None
    flags = {
        0: "Bajo voltaje ahora",
        1: "Frecuencia limitada ahora",
        2: "Reducción de rendimiento ahora",
        3: "Límite de temperatura ahora",
        16: "Ha habido bajo voltaje",
        17: "Se ha limitado la frecuencia",
        18: "Ha habido reducción de rendimiento",
        19: "Se ha alcanzado el límite de temperatura",
    }
    return {"raw": hex(value), "warnings": [txt for bit, txt in flags.items() if value & (1 << bit)]}


def ip_addresses():
    addrs = []
    try:
        out = subprocess.run(["hostname", "-I"], capture_output=True, text=True, timeout=3).stdout
        addrs = out.split()
    except Exception:
        pass
    return addrs


def split_ips(ips):
    """Separa la IP de Tailscale de las de la red local."""
    lan, ts = [], None
    for ip in ips:
        try:
            a = ipaddress.ip_address(ip)
        except ValueError:
            continue
        if a.version == 4 and a in TAILSCALE_NET:
            ts = ts or ip
        elif a.version == 4 and not a.is_loopback:
            lan.append(ip)
    return lan, ts


def model_name():
    return _read("/proc/device-tree/model").replace("\x00", "").strip() or platform.machine()


def identity(cfg):
    """Lo que la Pi cuenta de sí misma al ser encontrada (nunca el token)."""
    lan, ts = split_ips(ip_addresses())
    return {
        "agent": "saulet-pi",
        "version": VERSION,
        "name": cfg.get("name") or socket.gethostname(),
        "hostname": socket.gethostname(),
        "model": model_name(),
        "port": int(cfg["port"]),
        "lan_ips": lan,
        "tailscale_ip": ts,
        "pairing": bool(cfg.get("pair_code")),
    }


class Pairing:
    """Emparejado con código de 6 cifras, con bloqueo tras varios fallos."""
    MAX_FAILS = 5
    LOCK_S = 600

    def __init__(self):
        self.lock = threading.Lock()
        self.fails = 0
        self.locked_until = 0.0

    def check(self, cfg, code):
        with self.lock:
            now = time.time()
            if now < self.locked_until:
                mins = int((self.locked_until - now) // 60) + 1
                raise ApiError(429, f"Demasiados intentos. Espera {mins} min.")
            expected = str(cfg.get("pair_code") or "")
            if not expected:
                raise ApiError(403, "El emparejado con código está desactivado en esta Pi")
            if hmac.compare_digest(code.strip().encode(), expected.encode()):
                self.fails = 0
                return True
            self.fails += 1
            if self.fails >= self.MAX_FAILS:
                self.fails = 0
                self.locked_until = now + self.LOCK_S
            time.sleep(1.0)
            raise ApiError(401, "Código incorrecto")


def discovery_responder(cfg):
    """Contesta a las búsquedas de la app por UDP en la red local."""
    port = int(cfg.get("discovery_port", 8766))
    try:
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.bind(("0.0.0.0", port))
    except OSError as e:
        print(f"Búsqueda por Wi-Fi desactivada: no puedo abrir el puerto UDP {port} ({e})", flush=True)
        return
    while True:
        try:
            data, addr = sock.recvfrom(512)
            if not data.startswith(DISCOVER_MAGIC):
                continue
            ip = ipaddress.ip_address(addr[0])
            if not any(ip in n for n in cfg["_networks"] if n.version == ip.version):
                continue
            sock.sendto(json.dumps(identity(cfg), ensure_ascii=False).encode("utf-8"), addr)
        except Exception:
            time.sleep(0.2)


def service_states(names):
    result = []
    if not names or not shutil.which("systemctl"):
        return result
    for n in names:
        try:
            st = subprocess.run(["systemctl", "is-active", n], capture_output=True, text=True, timeout=3).stdout.strip()
        except Exception:
            st = "desconocido"
        result.append({"name": n, "state": st or "desconocido"})
    return result


def os_name():
    for line in _read("/etc/os-release").splitlines():
        if line.startswith("PRETTY_NAME="):
            return line.split("=", 1)[1].strip().strip('"')
    return platform.platform()


def build_status(cfg, cpu):
    uptime = float((_read("/proc/uptime") or "0").split()[0])
    try:
        load = list(os.getloadavg())
    except OSError:
        load = [0, 0, 0]
    du = shutil.disk_usage("/")
    model = model_name()
    return {
        "name": cfg.get("name") or socket.gethostname(),
        "hostname": socket.gethostname(),
        "model": model,
        "os": os_name(),
        "kernel": platform.release(),
        "agent_version": VERSION,
        "uptime_s": int(uptime),
        "cpu_percent": cpu.percent,
        "cpu_per_core": cpu.per_core,
        "load": [round(x, 2) for x in load],
        "temp_c": temperature(),
        "memory": meminfo(),
        "disk": {"total": du.total, "used": du.used, "percent": round(100.0 * du.used / du.total, 1)},
        "ips": ip_addresses(),
        "throttled": throttled(),
        "services": service_states(cfg.get("services", [])),
        "time": int(time.time()),
    }


# --------------------------------------------------------------------------
# Acciones
# --------------------------------------------------------------------------

def run_action(action):
    cmd = action["command"]
    timeout = int(action.get("timeout", 60))
    if action.get("background"):
        # Para reiniciar/apagar: respondemos antes de que la Pi se vaya.
        subprocess.Popen(
            ["/bin/sh", "-c", cmd],
            stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
            start_new_session=True,
        )
        return {"ok": True, "code": None, "output": "Lanzado en segundo plano."}
    try:
        p = subprocess.run(["/bin/sh", "-c", cmd], capture_output=True, text=True, timeout=timeout)
        out = (p.stdout + ("\n" + p.stderr if p.stderr else "")).strip()
        return {"ok": p.returncode == 0, "code": p.returncode, "output": out[-8000:]}
    except subprocess.TimeoutExpired:
        return {"ok": False, "code": None, "output": f"Tiempo agotado ({timeout} s)."}


# --------------------------------------------------------------------------
# Servidor HTTP
# --------------------------------------------------------------------------

class ApiError(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status = status
        self.message = message


class Handler(BaseHTTPRequestHandler):
    server_version = "SauletPi/" + VERSION
    protocol_version = "HTTP/1.1"

    # Silenciamos el log por petición; systemd ya guarda los errores.
    def log_message(self, fmt, *args):
        if os.environ.get("SAULET_PI_DEBUG"):
            super().log_message(fmt, *args)

    @property
    def cfg(self):
        return self.server.cfg

    # ---- utilidades ----
    def _client_allowed(self):
        try:
            ip = ipaddress.ip_address(self.client_address[0])
        except ValueError:
            return False
        if getattr(ip, "ipv4_mapped", None):
            ip = ip.ipv4_mapped
        return any(ip in net for net in self.cfg["_networks"] if ip.version == net.version)

    def _check_auth(self):
        header = self.headers.get("Authorization", "")
        token = header[7:] if header.startswith("Bearer ") else ""
        if not hmac.compare_digest(token.encode(), self.cfg["token"].encode()):
            time.sleep(1.0)  # frena intentos a ciegas
            raise ApiError(401, "Token incorrecto")

    def _send_json(self, status, obj):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _query(self):
        u = urlparse(self.path)
        return u.path.rstrip("/") or "/", {k: v[0] for k, v in parse_qs(u.query).items()}

    def _safe_path(self, rel):
        root = self.cfg["_root"]
        rel = (rel or "").lstrip("/")
        full = os.path.realpath(os.path.join(root, rel))
        if full != root and not full.startswith(root + os.sep):
            raise ApiError(403, "Ruta fuera de la carpeta permitida")
        return full

    def _rel(self, full):
        r = os.path.relpath(full, self.cfg["_root"])
        return "" if r == "." else r

    def _drain(self):
        self._body_started = True
        n = int(self.headers.get("Content-Length") or 0)
        while n > 0:
            chunk = self.rfile.read(min(CHUNK, n))
            if not chunk:
                break
            n -= len(chunk)

    # ---- despacho ----
    def _dispatch(self, method):
        self._body_started = False
        try:
            if not self._client_allowed():
                self._drain()
                raise ApiError(403, "Red no permitida")
            path, q = self._query()
            if path == "/api/ping" and method == "GET":
                return self._send_json(200, {"ok": True, "agent": "saulet-pi", "version": VERSION})
            if path == "/api/identity" and method == "GET":
                return self._send_json(200, identity(self.cfg))
            if path == "/api/pair" and method == "POST":
                self._drain()
                self.server.pairing.check(self.cfg, q.get("code", ""))
                info = identity(self.cfg)
                info["token"] = self.cfg["token"]
                return self._send_json(200, info)
            self._check_auth()
            route = getattr(self, "_route_" + method.lower())
            route(path, q)
        except ApiError as e:
            if method in ("PUT", "POST"):
                if getattr(self, "_body_started", False):
                    # El cuerpo quedó a medias: cerramos para no mezclarlo con otra petición.
                    self.close_connection = True
                else:
                    self._drain()
            self._send_json(e.status, {"ok": False, "error": e.message})
        except (BrokenPipeError, ConnectionResetError):
            pass
        except Exception as e:  # nunca tumbar el servidor
            try:
                self._send_json(500, {"ok": False, "error": f"Error interno: {e}"})
            except Exception:
                pass

    def do_GET(self):
        self._dispatch("GET")

    def do_POST(self):
        self._dispatch("POST")

    def do_PUT(self):
        self._dispatch("PUT")

    def do_DELETE(self):
        self._dispatch("DELETE")

    # ---- rutas ----
    def _route_get(self, path, q):
        if path == "/api/status":
            return self._send_json(200, build_status(self.cfg, self.server.cpu))
        if path == "/api/actions":
            acts = [
                {"id": a["id"], "label": a.get("label", a["id"]), "confirm": bool(a.get("confirm")),
                 "group": a.get("group", "")}
                for a in self.cfg["_actions"].values()
            ]
            return self._send_json(200, {"actions": acts})
        if path == "/api/files":
            return self._list_dir(q.get("path", ""))
        if path == "/api/files/download":
            return self._download(q.get("path", ""))
        raise ApiError(404, "No existe")

    def _route_post(self, path, q):
        self._drain()
        if path.startswith("/api/actions/"):
            aid = unquote(path[len("/api/actions/"):])
            action = self.cfg["_actions"].get(aid)
            if not action:
                raise ApiError(404, "Acción desconocida")
            return self._send_json(200, run_action(action))
        if path == "/api/files/mkdir":
            name = self._clean_name(q.get("name", ""))
            full = self._safe_path(os.path.join(q.get("path", ""), name))
            os.makedirs(full, exist_ok=True)
            return self._send_json(200, {"ok": True})
        raise ApiError(404, "No existe")

    def _route_put(self, path, q):
        if path != "/api/files/upload":
            raise ApiError(404, "No existe")
        name = self._clean_name(q.get("name", ""))
        folder = self._safe_path(q.get("path", ""))
        if not os.path.isdir(folder):
            raise ApiError(404, "La carpeta no existe")
        dest = self._safe_path(os.path.join(self._rel(folder), name))
        length = self.headers.get("Content-Length")
        chunked = "chunked" in self.headers.get("Transfer-Encoding", "").lower()
        limit = int(self.cfg["max_upload_mb"]) * 1024 * 1024
        if length and int(length) > limit:
            raise ApiError(413, "Archivo demasiado grande")
        tmp = dest + ".part"
        written = 0
        self._body_started = True
        try:
            with open(tmp, "wb") as f:
                if chunked:
                    while True:
                        size_line = self.rfile.readline().strip().split(b";")[0]
                        size = int(size_line or b"0", 16)
                        if size == 0:
                            self.rfile.readline()
                            break
                        remaining = size
                        while remaining:
                            chunk = self.rfile.read(min(CHUNK, remaining))
                            if not chunk:
                                raise ApiError(400, "Subida cortada")
                            f.write(chunk)
                            remaining -= len(chunk)
                            written += len(chunk)
                            if written > limit:
                                raise ApiError(413, "Archivo demasiado grande")
                        self.rfile.readline()
                else:
                    remaining = int(length or 0)
                    while remaining:
                        chunk = self.rfile.read(min(CHUNK, remaining))
                        if not chunk:
                            raise ApiError(400, "Subida cortada")
                        f.write(chunk)
                        remaining -= len(chunk)
                        written += len(chunk)
            os.replace(tmp, dest)
        finally:
            if os.path.exists(tmp):
                os.remove(tmp)
        return self._send_json(200, {"ok": True, "size": written, "path": self._rel(dest)})

    def _route_delete(self, path, q):
        if path != "/api/files":
            raise ApiError(404, "No existe")
        full = self._safe_path(q.get("path", ""))
        if full == self.cfg["_root"]:
            raise ApiError(403, "No se puede borrar la carpeta raíz")
        if os.path.isdir(full) and not os.path.islink(full):
            try:
                os.rmdir(full)
            except OSError:
                raise ApiError(409, "La carpeta no está vacía")
        elif os.path.lexists(full):
            os.remove(full)
        else:
            raise ApiError(404, "No existe")
        return self._send_json(200, {"ok": True})

    # ---- archivos ----
    @staticmethod
    def _clean_name(name):
        name = os.path.basename(name.strip())
        if not name or name in (".", "..") or "\x00" in name:
            raise ApiError(400, "Nombre no válido")
        return name

    def _list_dir(self, rel):
        full = self._safe_path(rel)
        if not os.path.isdir(full):
            raise ApiError(404, "La carpeta no existe")
        entries = []
        try:
            names = os.listdir(full)
        except PermissionError:
            raise ApiError(403, "Sin permiso para leer esta carpeta")
        for n in names:
            p = os.path.join(full, n)
            try:
                st = os.stat(p)
                is_dir = os.path.isdir(p)
            except OSError:
                continue
            entries.append({
                "name": n,
                "dir": is_dir,
                "size": 0 if is_dir else st.st_size,
                "mtime": int(st.st_mtime),
            })
        entries.sort(key=lambda e: (not e["dir"], e["name"].lower()))
        rel_path = self._rel(full)
        return self._send_json(200, {"path": rel_path, "root": self.cfg["_root"], "entries": entries})

    def _download(self, rel):
        full = self._safe_path(rel)
        if not os.path.isfile(full):
            raise ApiError(404, "El archivo no existe")
        try:
            f = open(full, "rb")
        except PermissionError:
            raise ApiError(403, "Sin permiso para leer el archivo")
        with f:
            size = os.fstat(f.fileno()).st_size
            self.send_response(200)
            self.send_header("Content-Type", "application/octet-stream")
            self.send_header("Content-Length", str(size))
            self.send_header("Content-Disposition",
                             "attachment; filename*=UTF-8''" + quote(os.path.basename(full)))
            self.end_headers()
            shutil.copyfileobj(f, self.wfile, CHUNK)


def main():
    cfg = load_config()
    try:
        server = ThreadingHTTPServer((cfg["bind"], int(cfg["port"])), Handler)
    except OSError as e:
        if e.errno == 98:
            sys.exit(f"ERROR: el puerto {cfg['port']} ya lo está usando otro programa "
                     f"(¿una versión antigua, pi-remote?). Mira cuál con: sudo ss -ltnp | grep {cfg['port']}")
        sys.exit(f"ERROR: no puedo abrir el puerto {cfg['port']}: {e}")
    server.daemon_threads = True
    server.cfg = cfg
    server.cpu = CpuSampler()
    server.pairing = Pairing()
    if cfg.get("discovery"):
        threading.Thread(target=discovery_responder, args=(cfg,), daemon=True).start()
    print(f"Saulet Pi Controller {VERSION} escuchando en {cfg['bind']}:{cfg['port']} · archivos: {cfg['_root']}", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
