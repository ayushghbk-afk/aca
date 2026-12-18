# Security Architecture & Threat Model

1. **Loopback-Only Binding**: `LocalApiServer` binds strictly to `127.0.0.1`. It never binds to `0.0.0.0` or Wi-Fi interfaces, and `network_security_config.xml` disables non-loopback cleartext traffic.
2. **Keystore-Protected Bearer Token**: A 256-bit cryptographically random token (`aca_...`) is encrypted at rest via `AndroidKeyStore` (`AES/GCM/NoPadding`) and validated using constant-time `MessageDigest.isEqual`. Tokens can be rotated in one tap.
3. **Rate Limiting & Payload Caps**:
   - Request bodies are capped at `256 KB` (`413 Payload Too Large`).
   - Sliding-window rate limiter defaults to `120 req/min` per client (`429 Too Many Requests` + `Retry-After`).
   - Socket read & handler timeouts (`15s`) prevent resource exhaustion.
4. **Password Redaction**: `AccessibilityEngine` checks `node.isPassword` on every node and replaces text with `"[REDACTED_PASSWORD]"`. `type_text` never echoes password field contents back.
5. **Sensitive Action Confirmation**: Actions matching `file_delete`, payment/checkout, messaging, or account-modification keywords (or `sensitive: true`) pause for explicit user approval via notification or the Dashboard.
6. **Emergency Stop**: Available in both the Control Dashboard and persistent foreground notification. Immediately blocks all mutating endpoints with `423 Locked` and cancels pending confirmations.
7. **Scoped File Access (SAF)**: No broad `READ_EXTERNAL_STORAGE` or `MANAGE_EXTERNAL_STORAGE` permissions. File operations are strictly confined to user-selected `ACTION_OPEN_DOCUMENT_TREE` URIs with `..` path traversal checks.
8. **Bounded Audit Trail**: Up to 500 recent API/UI actions are logged locally in Room (`aca_control.db`) with automatic pruning.
