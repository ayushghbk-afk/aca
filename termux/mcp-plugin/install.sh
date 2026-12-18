#!/data/data/com.termux/files/usr/bin/bash
# Installs the "aca" tool into a running Termux Rust MCP server.
# Run termux/install.sh first (installs aca-cli and creates the config).
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEST="${MCP_PLUGIN_DIR:-$HOME/.termux-mcp/plugins}/aca"
mkdir -p "$DEST"
cp "$HERE/plugin.json" "$HERE/run.py" "$DEST/"
cp "$HERE/../aca_client.py" "$DEST/aca_client.py"
chmod 755 "$DEST/run.py"
echo "[ACA] Plugin installed at $DEST"
echo "[ACA] In your MCP client, call plugin_run name=aca input={\"args\":[\"status\"]}"
