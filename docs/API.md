# Android Control API (ACA) — HTTP & WebSocket API Reference (`v1`)

Base URL: `http://127.0.0.1:8787` (loopback only, configurable port `1024–65535`).

## Authentication

All `/api/v1/*` endpoints except `/api/v1/health` require:

```
Authorization: Bearer <ACA_TOKEN>
```

Optional header for client tracking and per-client rate limiting:

```
X-Client-Id: rust-mcp-bridge
```

## Standard Response Envelope

Every action returns structured JSON distinguishing acceptance, dispatch, verification, failure, and permission/service state:

```json
{
  "success": true,
  "action": "tap",
  "status": "verified",
  "message": "Tap at (540, 1200) dispatched and UI change verified",
  "verified": true,
  "timestamp_ms": 1734520000000,
  "data": {}
}
```

`status` values:
- `accepted` — Request validated and accepted
- `dispatched` — Android accepted the gesture/intent, but no UI delta was observed within the settle window (`verified: false`)
- `verified` — Action dispatched AND post-action state/hierarchy change confirmed (`verified: true`)
- `failed` — Invalid input, out-of-bounds coordinates, element not found, or Android rejected action
- `permission_unavailable` — Required permission/module disabled or not granted
- `service_disconnected` — Accessibility or Notification Listener service is disconnected
- `confirmation_required` — Sensitive action paused for explicit user approval (`HTTP 202`)
- `automation_disabled` — Automation paused or Emergency Stop active (`HTTP 423`)

## Endpoints

| Method | Path | Body / Query | Notes |
|---|---|---|---|
| `GET` | `/api/v1/health` | — | Unauthenticated liveness check |
| `GET` | `/api/v1/status` | — | Service, permissions, screen metrics, module flags |
| `GET` | `/api/v1/device/info` | — | Hardware, Android SDK, battery, storage, network, sensors |
| `GET` | `/api/v1/screen/dump` | — | Full UI tree + interactive nodes + `hierarchy_hash` |
| `POST` | `/api/v1/screen/find` | `{"query":"...", "by":"any|text|content_description|resource_id|node_id|clickable|editable", "exact":false}` | Search visible UI nodes |
| `GET` | `/api/v1/screen/screenshot` | `?include_base64=true` | PNG via MediaProjection or AccessibilityService |
| `POST` | `/api/v1/touch/tap` | `{"x":540, "y":1200, "sensitive":false}` | Bounds-checked tap gesture |
| `POST` | `/api/v1/touch/long_press` | `{"x":540, "y":1200, "duration_ms":650}` | Bounds-checked long press |
| `POST` | `/api/v1/touch/swipe` | `{"x1":540, "y1":1800, "x2":540, "y2":600, "duration_ms":320}` | Bounds-checked swipe |
| `POST` | `/api/v1/touch/scroll` | `{"direction":"down|up|left|right", "identifier":"", "mode":"auto|semantic|gesture"}` | Scroll container or gesture |
| `POST` | `/api/v1/ui/click` | `{"identifier":"...", "by":"any", "long_press":false, "sensitive":false}` | Prefer semantic click |
| `POST` | `/api/v1/ui/type` | `{"text":"...", "identifier":"...", "by":"any"}` | Sets text and verifies (redacts passwords) |
| `POST` | `/api/v1/system/action` | `{"action":"back|home|recents|notifications|quick_settings|settings|wifi_settings|bluetooth_settings|app_settings", "package_name":""}` | Supported Android system actions |
| `GET` | `/api/v1/apps` | `?include_system=true` | List launchable applications |
| `GET` | `/api/v1/apps/metadata` | `?package_name=...` | App version & target SDK metadata |
| `POST` | `/api/v1/apps/launch` | `{"package_name":"..."}` | Launch app and verify foreground |
| `POST` | `/api/v1/apps/switch` | `{"package_name":"..."}` | Bring app to front or open Recents |
| `GET` | `/api/v1/notifications` | — | List active permitted notifications |
| `POST` | `/api/v1/notifications/dismiss` | `{"key":"..."}` | Dismiss clearable notification |
| `POST` | `/api/v1/notifications/open` | `{"key":"..."}` | Open notification contentIntent |
| `GET` | `/api/v1/files/folders` | — | List SAF-authorized document trees |
| `POST` | `/api/v1/files/list` | `{"tree_uri":"...", "path":""}` | List files inside SAF folder |
| `POST` | `/api/v1/files/read` | `{"tree_uri":"...", "path":"...", "encoding":"utf8|base64"}` | Max 512 KB |
| `POST` | `/api/v1/files/write` | `{"tree_uri":"...", "path":"...", "content":"...", "mime_type":"text/plain", "encoding":"utf8|base64"}` | Max 512 KB |
| `POST` | `/api/v1/files/mkdir` | `{"tree_uri":"...", "path":"..."}` | Create directory in SAF tree |
| `POST` | `/api/v1/files/delete` | `{"tree_uri":"...", "path":"...", "wait_for_confirmation":false}` | Always gated by confirmation |
| `GET` | `/api/v1/confirmations/{id}` | — | Poll user approval decision |
| `POST` | `/api/v1/emergency_stop` | `{"reason":"..."}` | Immediately halt all automation |
| `GET` | `/api/v1/events` | `Upgrade: websocket` | RFC 6455 real-time UI/notification stream |
