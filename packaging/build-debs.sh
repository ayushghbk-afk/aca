#!/usr/bin/env bash
# build-debs.sh <termux-rust-mcp binary> <mcp version> <aca version> -> dist/*.deb
set -euo pipefail
BIN="$1"; MCPV="$2"; ACAV="$3"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/dist"; PFX="data/data/com.termux/files/usr"
rm -rf "$OUT" "$ROOT/.pkg"; mkdir -p "$OUT"

# ---- mcp ----
S="$ROOT/.pkg/mcp"; mkdir -p "$S/$PFX/bin" "$S/DEBIAN"
install -m 755 "$BIN" "$S/$PFX/bin/termux-rust-mcp"
install -m 755 "$ROOT/packaging/mcp/mcp" "$S/$PFX/bin/mcp"
install -m 755 "$ROOT/packaging/mcp/postinst" "$S/DEBIAN/postinst"
cat > "$S/DEBIAN/control" <<C
Package: mcp
Version: $MCPV
Architecture: aarch64
Maintainer: ayushghbk-afk
Depends: cloudflared, curl
Recommends: python
Section: utils
Description: Termux MCP server (shell, files, jobs, memory, plugins) with Cloudflare tunnel
 Run "mcp start" to start the server and get a connector URL for Claude.
C
find "$S" -type d -exec chmod 755 {} +
dpkg-deb --root-owner-group -Zgzip -b "$S" "$OUT/mcp_${MCPV}_aarch64.deb"

# ---- aca ----
S="$ROOT/.pkg/aca"; mkdir -p "$S/$PFX/bin" "$S/$PFX/share/aca/mcp-plugin" "$S/DEBIAN"
install -m 755 "$ROOT/termux/aca_client.py" "$S/$PFX/bin/aca-cli"
install -m 755 "$ROOT/packaging/aca/aca-setup" "$S/$PFX/bin/aca-setup"
install -m 644 "$ROOT/termux/mcp-plugin/plugin.json" "$ROOT/termux/mcp-plugin/run.py" "$S/$PFX/share/aca/mcp-plugin/"
install -m 755 "$ROOT/packaging/aca/postinst" "$S/DEBIAN/postinst"
sed -i '1s|.*|#!/data/data/com.termux/files/usr/bin/python3|' "$S/$PFX/bin/aca-cli"
cat > "$S/DEBIAN/control" <<C
Package: aca
Version: $ACAV
Architecture: aarch64
Maintainer: ayushghbk-afk
Depends: python
Recommends: mcp
Section: utils
Description: Android Control API client for Termux (aca-cli) and the aca MCP tool
 Controls the phone through the ACA Control app. Installs the "aca" tool into the mcp server.
C
find "$S" -type d -exec chmod 755 {} +
dpkg-deb --root-owner-group -Zgzip -b "$S" "$OUT/aca_${ACAV}_aarch64.deb"
rm -rf "$ROOT/.pkg"; ls -la "$OUT"
