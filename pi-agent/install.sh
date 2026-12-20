#!/usr/bin/env bash
# Instala el agente de Saulet Pi Controller como servicio de systemd.
# Uso:  sudo ./install.sh            (desde la carpeta pi-agent)
#       sudo ./install.sh --sin-bluetooth   (no instala la señal Bluetooth)
set -euo pipefail

if [[ $EUID -ne 0 ]]; then
  echo "Ejecuta con sudo:  sudo ./install.sh" >&2
  exit 1
fi

WITH_BT=1
[[ "${1:-}" == "--sin-bluetooth" ]] && WITH_BT=0

RUN_USER="${SUDO_USER:-pi}"
RUN_HOME="$(getent passwd "$RUN_USER" | cut -d: -f6)"
DEST=/opt/saulet-pi
SRC="$(cd "$(dirname "$0")" && pwd)"

command -v python3 >/dev/null || { echo "Falta python3: sudo apt install python3" >&2; exit 1; }

# Versión antigua con otro nombre: ocupa el mismo puerto, la quitamos.
if [[ -f /etc/systemd/system/pi-remote.service ]]; then
  echo "==> Quitando la versión antigua (pi-remote), que ocupa el mismo puerto"
  systemctl disable --now pi-remote.service 2>/dev/null || true
  rm -f /etc/systemd/system/pi-remote.service /etc/sudoers.d/pi-remote
fi

echo "==> Copiando el agente a $DEST"
install -d -m 755 "$DEST"
install -m 755 "$SRC/agent.py" "$DEST/agent.py"
install -m 755 "$SRC/ble_advertise.py" "$DEST/ble_advertise.py"

if [[ ! -f "$DEST/config.json" ]]; then
  echo "==> Creando config.json con un token y un código de emparejado nuevos"
  python3 - "$SRC/config.example.json" "$DEST/config.json" "$RUN_HOME" "$(hostname)" <<'PY'
import json, secrets, sys
src, dst, home, host = sys.argv[1:]
cfg = json.load(open(src, encoding="utf-8"))
cfg["token"] = secrets.token_urlsafe(32)
cfg["pair_code"] = f"{secrets.randbelow(10**6):06d}"
cfg["files_root"] = home
cfg["name"] = host
json.dump(cfg, open(dst, "w", encoding="utf-8"), indent=2, ensure_ascii=False)
PY
else
  echo "==> config.json ya existe: lo conservo y añado lo nuevo si falta"
  python3 - "$DEST/config.json" <<'PY'
import json, secrets, sys
p = sys.argv[1]
cfg = json.load(open(p, encoding="utf-8"))
cfg.setdefault("allow_lan", True)
cfg.setdefault("discovery", True)
cfg.setdefault("discovery_port", 8766)
if not cfg.get("pair_code"):
    cfg["pair_code"] = f"{secrets.randbelow(10**6):06d}"
json.dump(cfg, open(p, "w", encoding="utf-8"), indent=2, ensure_ascii=False)
PY
fi
# Solo root puede editar la configuración (las acciones se ejecutan con tu usuario)
chown root:"$RUN_USER" "$DEST/config.json"
chmod 640 "$DEST/config.json"

echo "==> Permitiendo reiniciar y apagar sin contraseña (solo esos dos comandos)"
cat > /etc/sudoers.d/saulet-pi <<EOF
$RUN_USER ALL=(root) NOPASSWD: /usr/bin/systemctl reboot, /usr/bin/systemctl poweroff
EOF
chmod 440 /etc/sudoers.d/saulet-pi
visudo -cf /etc/sudoers.d/saulet-pi >/dev/null

echo "==> Creando el servicio saulet-pi"
cat > /etc/systemd/system/saulet-pi.service <<EOF
[Unit]
Description=Saulet Pi Controller (agente para la app del móvil)
After=network-online.target tailscaled.service
Wants=network-online.target

[Service]
User=$RUN_USER
ExecStart=/usr/bin/python3 $DEST/agent.py
Environment=SAULET_PI_CONFIG=$DEST/config.json
Restart=always
RestartSec=3
Nice=5

[Install]
WantedBy=multi-user.target
EOF

BT_STATE="no instalada"
if [[ $WITH_BT -eq 1 ]]; then
  if [[ -d /sys/class/bluetooth ]] && ls /sys/class/bluetooth/ 2>/dev/null | grep -q hci; then
    echo "==> Preparando la señal Bluetooth"
    if ! python3 -c "import dbus, gi" 2>/dev/null; then
      apt-get install -y python3-dbus python3-gi >/dev/null || echo "   (no pude instalar python3-dbus/python3-gi; la señal Bluetooth no funcionará)"
    fi
    command -v rfkill >/dev/null && rfkill unblock bluetooth || true
    cat > /etc/systemd/system/saulet-pi-ble.service <<EOF
[Unit]
Description=Saulet Pi Controller (señal Bluetooth para encontrar la Pi)
After=bluetooth.service network-online.target
Requires=bluetooth.service

[Service]
ExecStart=/usr/bin/python3 $DEST/ble_advertise.py
Environment=SAULET_PI_CONFIG=$DEST/config.json
Restart=on-failure
RestartSec=15

[Install]
WantedBy=multi-user.target
EOF
    BT_STATE="activa"
  else
    echo "==> Esta Pi no tiene Bluetooth activo: me salto la señal Bluetooth"
  fi
fi

echo "==> Creando el comando saulet-pi-info"
cat > /usr/local/bin/saulet-pi-info <<EOF
#!/bin/sh
# Muestra los datos para añadir esta Pi a la app.
exec sudo python3 - <<'PY'
import json, subprocess
c = json.load(open("$DEST/config.json"))
ips = subprocess.run(["hostname", "-I"], capture_output=True, text=True).stdout.split()
ts = [i for i in ips if i.startswith("100.")]
lan = [i for i in ips if not i.startswith("100.") and ":" not in i]
print()
print("  Saulet Pi Controller ·", c.get("name"))
print("  Código de emparejado:", c.get("pair_code") or "(desactivado)")
print("  Dirección Tailscale: ", ", ".join(ts) or "(Tailscale no activo)")
print("  Dirección en casa:   ", ", ".join(lan) or "-")
print("  Puerto:              ", c.get("port"))
print("  Token:               ", c.get("token"))
print()
PY
EOF
chmod 755 /usr/local/bin/saulet-pi-info

systemctl daemon-reload
systemctl enable --now saulet-pi.service
systemctl restart saulet-pi.service
if [[ -f /etc/systemd/system/saulet-pi-ble.service ]]; then
  systemctl enable --now saulet-pi-ble.service || true
  systemctl restart saulet-pi-ble.service || true
fi

# Comprobamos de verdad que arranca y contesta.
OK=0
for i in 1 2 3 4 5 6; do
  sleep 1
  if systemctl is-active --quiet saulet-pi.service && \
     python3 -c "import urllib.request,json,sys; p=json.load(open('$DEST/config.json'))['port']; urllib.request.urlopen(f'http://127.0.0.1:{p}/api/ping', timeout=2)" 2>/dev/null; then
    OK=1; break
  fi
done
if [[ $OK -ne 1 ]]; then
  echo
  echo "================================================================"
  echo " ✗ El servicio saulet-pi NO ha arrancado. Este es el error:"
  echo "----------------------------------------------------------------"
  journalctl -u saulet-pi.service -n 25 --no-pager 2>/dev/null | tail -25 || true
  echo "----------------------------------------------------------------"
  echo " Prueba a mano:  sudo -u $RUN_USER SAULET_PI_CONFIG=$DEST/config.json python3 $DEST/agent.py"
  echo " O ejecuta:      sudo ./diagnostico.sh   y manda lo que salga."
  echo "================================================================"
  exit 1
fi

echo
echo "================================================================"
echo " ✓ Saulet Pi Controller instalado y en marcha."
echo " Señal Bluetooth: $BT_STATE"
/usr/local/bin/saulet-pi-info
if ! command -v tailscale >/dev/null; then
  echo "  Para usarla fuera de casa instala Tailscale:"
  echo "    curl -fsSL https://tailscale.com/install.sh | sh && sudo tailscale up"
  echo
fi
echo "  En la app: pulsa la lupa (Buscar), toca esta Pi y escribe el código."
echo "  Ver estos datos otra vez:  saulet-pi-info"
echo "================================================================"
