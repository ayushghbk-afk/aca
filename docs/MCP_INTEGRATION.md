# Integrating Your Existing Rust MCP Server with ACA

ACA is intentionally decoupled from your existing Rust MCP server:
- The **Android APK** exposes the authenticated `127.0.0.1:8787` HTTP/WebSocket bridge.
- The **Termux client (`aca-cli`)** provides a zero-dependency CLI & Python wrapper.
- Your **existing Rust MCP server** remains untouched and solely owned by you.

## Ready-made option: the `aca` plugin (recommended)

`termux/mcp-plugin/` is a drop-in tool for the Termux Rust MCP server in `examples/termux-rust-mcp/`:

```bash
bash termux/install.sh            # aca-cli + ~/.config/aca/config.json (add your token)
bash termux/mcp-plugin/install.sh # installs the plugin into ~/.termux-mcp/plugins/aca
```

Call it with `plugin_run` name `aca`, input `{"args": ["click", "Wi-Fi", "--by", "text"]}`. `args` is exactly what you would type after `aca-cli`. The result is ACA's JSON envelope (`status`, `verified`, `confirmation_required`, `automation_disabled`), so the agent sees whether the UI really changed. `watch` is blocked because it never ends; run it with `job_start` instead.

## Option A: Direct Localhost HTTP from Rust (`reqwest` / `ureq`)

Read `ACA_URL` (default `http://127.0.0.1:8787`) and `ACA_TOKEN` from `~/.config/aca/config.json` or environment variables:

```rust
// Example snippet for your existing Rust MCP tool handler
let client = reqwest::Client::builder()
    .timeout(std::time::Duration::from_secs(15))
    .build()?;

let resp = client
    .post(format!("{}/api/v1/ui/click", aca_url))
    .bearer_auth(&aca_token)
    .header("X-Client-Id", "rust-mcp-server")
    .json(&serde_json::json!({
        "identifier": "Settings",
        "by": "text"
    }))
    .send()
    .await?;

let status = resp.status();
let body: serde_json::Value = resp.json().await?;
```

### Handling Confirmation & Safety Codes in MCP Tools

1. **HTTP `202 Accepted` (`status == "confirmation_required"`)**: Return `confirmation_id` to the AI agent and inform it that the phone owner must tap **Approve** in the ACA notification or dashboard. Your MCP tool can poll `GET /api/v1/confirmations/{id}` or pass `"wait_for_confirmation": true` (blocks up to 30s).
2. **HTTP `423 Locked` (`status == "automation_disabled"`)**: Emergency Stop or pause is active on the phone. Do not retry aggressively; report to the AI agent that automation is paused by the device owner.
3. **HTTP `429 Too Many Requests`**: Respect the `Retry-After` header.
4. **Verification semantics**: Always surface `verified: true | false` to the LLM so it knows whether the UI actually changed or only the gesture was dispatched.

## Option B: Subprocess Invocation via `aca-cli`

If your Rust MCP prefers executing a local command in Termux:

```rust
let output = tokio::process::Command::new("aca-cli")
    .args(["click", "Wi-Fi", "--by", "text"])
    .output()
    .await?;
let json: serde_json::Value = serde_json::from_slice(&output.stdout)?;
```

## Real-Time Screen & Notification Events

Subscribe to `ws://127.0.0.1:8787/api/v1/events` (with `Authorization: Bearer <token>`) or spawn `aca-cli watch` to receive JSON-lines for:
- `window_changed`
- `screen_changed`
- `notification_posted` / `notification_removed`
- `confirmation_required` / `confirmation_resolved`
- `emergency_stop`
