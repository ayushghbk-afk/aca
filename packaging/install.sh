#!/data/data/com.termux/files/usr/bin/bash
# One-command setup for Termux:
#   curl -fsSL https://ayushghbk-afk.github.io/aca/install.sh | bash
set -euo pipefail
REPO_URL="https://ayushghbk-afk.github.io/aca"
P="${PREFIX:-/data/data/com.termux/files/usr}"
[ "$(dpkg --print-architecture)" = "aarch64" ] || { echo "Only aarch64 phones are supported."; exit 1; }
mkdir -p "$P/etc/apt/sources.list.d"
echo "deb [trusted=yes] $REPO_URL stable main" > "$P/etc/apt/sources.list.d/aca.list"
pkg update -y
pkg install -y mcp aca
echo
echo "Starting the MCP server..."
mcp start
echo "Next: install the ACA Control app (GitHub Releases), start its server, then run: aca-setup"
