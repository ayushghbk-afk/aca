#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

echo "[ACA] Installing Termux client prerequisites..."
pkg update -y
pkg install -y python curl jq

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CONFIG_DIR="${HOME}/.config/aca"
BIN_DIR="${PREFIX}/bin"

mkdir -p "${CONFIG_DIR}"
chmod 700 "${CONFIG_DIR}"

cp "${SCRIPT_DIR}/aca_client.py" "${BIN_DIR}/aca-cli"
chmod 755 "${BIN_DIR}/aca-cli"

if [ ! -f "${CONFIG_DIR}/config.json" ]; then
  cp "${SCRIPT_DIR}/config.example.json" "${CONFIG_DIR}/config.json"
  chmod 600 "${CONFIG_DIR}/config.json"
  echo "[ACA] Created ${CONFIG_DIR}/config.json (edit token from ACA Control -> Settings)."
else
  echo "[ACA] Keeping existing ${CONFIG_DIR}/config.json"
fi

echo ""
echo "[ACA] Installation complete!"
echo "Next steps:"
echo "  1. Open ACA Control app -> Control -> Start Server."
echo "  2. Copy your Bearer token from ACA Control -> Settings -> API Token."
echo "  3. Put the token into ${CONFIG_DIR}/config.json (or export ACA_TOKEN=...)."
echo "  4. Test connection: aca-cli health && aca-cli status"
