# Example MCP server: Termux Rust MCP (v3.3.0)

The MCP server this project was built and tested with. It gives an AI client a
shell, files, jobs, memory and plugins on the phone, and the `aca` plugin in
`../../termux/mcp-plugin` adds phone control (tap, type, read the screen) on top.

```
AI client ──MCP──> Termux Rust MCP ──plugin_run "aca"──> aca-cli ──127.0.0.1:8787──> ACA app ──> Android
```

## Ports
- MCP server: `127.0.0.1:8765` (`MCP_PORT` to change)
- ACA app: `127.0.0.1:8787` (changed from 8765 so the two never collide)

## Set up
```bash
# 1. MCP server (builds with Rust, starts a Cloudflare quick tunnel)
cd examples/termux-rust-mcp && chmod +x *.sh && ./install.sh && ./run-all.sh

# 2. ACA client + config (paste the token from ACA Control -> Settings)
cd ../../termux && bash install.sh

# 3. Add the aca tool to the MCP server
bash mcp-plugin/install.sh
```
Then from your AI client: `plugin_run` with `name: "aca"` and `input: {"args": ["status"]}`.

## Safety
- ACA only listens on 127.0.0.1 and needs its Bearer token; the MCP server needs its own token (in the connector URL). Keep both secret and never commit them.
- Deletes and sensitive taps need approval on the phone, and Emergency Stop in the ACA app halts everything.
- Anyone with the MCP URL has a shell on the phone, so use a spare device and stop the tunnel when done.
