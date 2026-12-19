#!/usr/bin/env bash
# Instala el agente Saulet Pi Controller como servicio de systemd.
# Uso:  sudo ./install.sh            (desde la carpeta pi-agent)
set -euo pipefail

if [[ $EUID -ne 0 ]]; then
  echo "Ejecuta con sudo:  sudo ./install.sh" >&2
  exit 1
fi

RUN_USER="${SUDO_USER:-pi}"
RUN_HOME="$(getent passwd "$RUN_USER" | cut -d: -f6)"
DEST=/opt/saulet-pi
SRC="$(cd "$(dirname "$0")" && pwd)"

command -v python3 >/dev/null || { echo "Falta python3: sudo apt install python3" >&2; exit 1; }

echo "==> Copiando el agente a $DEST"
install -d -m 755 "$DEST"
install -m 755 "$SRC/agent.py" "$DEST/agent.py"

if [[ ! -f "$DEST/config.json" ]]; then
  echo "==> Creando config.json con un token nuevo"
  TOKEN="$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')"
  python3 - "$SRC/config.example.json" "$DEST/config.json" "$TOKEN" "$RUN_HOME" "$(hostname)" <<'PY'
import json, sys
src, dst, token, home, host = sys.argv[1:]
cfg = json.load(open(src, encoding="utf-8"))
cfg["token"] = token
cfg["files_root"] = home
cfg["name"] = host
json.dump(cfg, open(dst, "w", encoding="utf-8"), indent=2, ensure_ascii=False)
PY
else
  echo "==> config.json ya existe: lo conservo"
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

systemctl daemon-reload
systemctl enable --now saulet-pi.service
sleep 1

TOKEN_NOW="$(python3 -c "import json;print(json.load(open('$DEST/config.json'))['token'])")"
PORT_NOW="$(python3 -c "import json;print(json.load(open('$DEST/config.json'))['port'])")"
TS_IP="$(command -v tailscale >/dev/null && tailscale ip -4 2>/dev/null | head -n1 || true)"

echo
echo "================================================================"
echo " Saulet Pi Controller instalado y en marcha."
echo
if [[ -n "$TS_IP" ]]; then
  echo "  Dirección (Tailscale): $TS_IP   o   $(hostname)"
else
  echo "  Tailscale no está instalado o no ha iniciado sesión todavía:"
  echo "    curl -fsSL https://tailscale.com/install.sh | sh"
  echo "    sudo tailscale up"
fi
echo "  Puerto: $PORT_NOW"
echo "  Token:  $TOKEN_NOW"
echo
echo "  Mete estos datos en la app (botón +)."
echo "  Estado del servicio:  systemctl status saulet-pi"
echo "  Editar acciones:      sudo nano $DEST/config.json && sudo systemctl restart saulet-pi"
echo "================================================================"
