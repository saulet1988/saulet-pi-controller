#!/usr/bin/env bash
# Desinstala el agente Saulet Pi Controller.  Uso: sudo ./uninstall.sh
set -euo pipefail
[[ $EUID -eq 0 ]] || { echo "Ejecuta con sudo" >&2; exit 1; }
systemctl disable --now saulet-pi.service 2>/dev/null || true
rm -f /etc/systemd/system/saulet-pi.service /etc/sudoers.d/saulet-pi
systemctl daemon-reload
rm -rf /opt/saulet-pi
echo "Saulet Pi Controller desinstalado."
