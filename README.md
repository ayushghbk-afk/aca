# ACA: Android Control API + Termux MCP server

One repo, two products, both built by GitHub Actions.

| Product | Folder | Built by | Output |
|---|---|---|---|
| **ACA Control** Android app (accessibility service + local API on `127.0.0.1:8787`) | `android/` | `.github/workflows/android.yml` | `aca-control.apk` on every release |
| **Termux MCP server** (compiled Rust, aarch64) + `aca` client/tool | `mcp/`, `termux/`, `packaging/` | `.github/workflows/mcp.yml` | `mcp` and `aca` Termux packages in an apt repo |

## Install

**1. Phone app:** download `aca-control.apk` from [Releases](../../releases/latest), install it, turn on its accessibility service, tap Start Server.

**2. Termux, one command:**
```bash
curl -fsSL https://ayushghbk-afk.github.io/aca/install.sh | bash
```
It adds the apt repo, runs `pkg install mcp aca`, and starts the MCP server and tunnel, then prints the connector URL for Claude. After that, plain `pkg install mcp aca` and `pkg upgrade` work.

**3. Link the app:** `aca-setup` (paste the token from ACA Control, Settings). Then the `aca` tool works from the MCP server: `plugin_run` name `aca`, input `{"args":["status"]}`.

## Commands
`mcp start | stop | restart | status | url | logs | token | autostart on|off` and `aca-cli --help`.

## Notes
- The apt repo is unsigned (`trusted=yes`) and aarch64 only. Everything installs from this repo's GitHub Pages.
- The APK is signed with a shared debug key so builds update over each other. Don't treat it as a Play Store signature.
- Security: the MCP URL gives shell access to the phone. Keep it secret and use a spare device. See `docs/SECURITY.md`.

Docs: [API](docs/API.md), [MCP integration](docs/MCP_INTEGRATION.md), [install without a PC](docs/INSTALL_NO_PC.md), [testing](docs/TESTING.md). `mcp/README.md` covers the server.
