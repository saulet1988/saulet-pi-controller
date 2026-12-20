#!/usr/bin/env bash
# Reúne todo lo necesario para saber por qué no funciona el agente.
# Uso:  sudo ./diagnostico.sh        (no muestra el token)
DEST=/opt/saulet-pi
CFG=$DEST/config.json
sec() { echo; echo "===== $* ====="; }

sec "Sistema"
grep PRETTY_NAME /etc/os-release 2>/dev/null
{ tr -d '\0' < /proc/device-tree/model; } 2>/dev/null; echo
echo "Python: $(python3 --version 2>&1)  ($(command -v python3))"
echo "Usuario que instaló: ${SUDO_USER:-?}"

sec "Archivos"
ls -la "$DEST" 2>&1
grep -E "^(User|ExecStart)=" /etc/systemd/system/saulet-pi.service 2>&1

sec "Configuración (sin el token)"
python3 - "$CFG" <<'PY' 2>&1
import json, sys
try:
    c = json.load(open(sys.argv[1], encoding="utf-8"))
except Exception as e:
    print("NO SE PUEDE LEER:", e); sys.exit()
c["token"] = "(oculto, %d caracteres)" % len(str(c.get("token", "")))
c["pair_code"] = "(oculto)" if c.get("pair_code") else "(vacío)"
c.pop("actions", None)
print(json.dumps(c, indent=1, ensure_ascii=False))
PY

sec "Estado del servicio"
systemctl status saulet-pi --no-pager -l 2>&1 | head -15

sec "Últimos mensajes del servicio"
journalctl -u saulet-pi -n 30 --no-pager 2>&1 | tail -30

sec "¿Versión antigua instalada?"
systemctl is-active pi-remote 2>/dev/null && echo "SÍ: pi-remote sigue activo (ocupa el puerto)" || echo "no"

sec "¿Quién usa los puertos 8765/8766?"
ss -ltnup 2>/dev/null | grep -E ":876[56]\b" || echo "nadie"

sec "Prueba a mano (5 s) como el usuario del servicio"
U=$(grep -E "^User=" /etc/systemd/system/saulet-pi.service 2>/dev/null | cut -d= -f2)
if systemctl is-active --quiet saulet-pi; then
  echo "(el servicio ya está en marcha; no hace falta)"
else
  sudo -u "${U:-$SUDO_USER}" SAULET_PI_CONFIG=$CFG timeout 5 python3 $DEST/agent.py 2>&1 | tail -15
  echo "(código de salida: ${PIPESTATUS[0]}; 124 = siguió en marcha hasta el final, bien)"
fi

sec "¿Contesta en la propia Pi?"
P=$(python3 -c "import json;print(json.load(open('$CFG'))['port'])" 2>/dev/null || echo 8765)
python3 -c "import urllib.request;print(urllib.request.urlopen('http://127.0.0.1:$P/api/ping',timeout=3).read().decode())" 2>&1 | tail -1

sec "Red"
echo "IPs: $(hostname -I)"
command -v tailscale >/dev/null && tailscale status 2>&1 | head -5 || echo "Tailscale no instalado"

sec "Bluetooth"
systemctl is-active saulet-pi-ble 2>&1
journalctl -u saulet-pi-ble -n 8 --no-pager 2>&1 | tail -8
echo
echo "Copia todo lo de arriba y pégalo en el chat."
