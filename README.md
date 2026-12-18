# ACA: Android Control API

An Android app that exposes an authenticated, localhost-only API (HTTP + WebSocket) so Termux, and an AI agent through an MCP server, can see and operate the phone: read the screen, tap, swipe, type, launch apps, read notifications and use folders you approve.

- `app/`: the ACA Control Android app (Kotlin, accessibility service + local server on `127.0.0.1:8787`)
- `termux/`: `aca-cli` client, installer and **`mcp-plugin/`**, the `aca` tool for the Termux Rust MCP server
- `examples/termux-rust-mcp/`: the MCP server this was built with
- `docs/`: [API](docs/API.md), [MCP integration](docs/MCP_INTEGRATION.md), [install without a PC](docs/INSTALL_NO_PC.md), [security](docs/SECURITY.md), [testing](docs/TESTING.md)

Quick start: install the APK, enable the accessibility service, copy the token, run `termux/install.sh`, then `termux/mcp-plugin/install.sh` and `aca-cli status`.
