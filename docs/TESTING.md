# Testing & Verification Guide

## 1. Local JVM & Robolectric Tests
Run all unit and Robolectric tests:

```bash
./gradlew :app:testDebugUnitTest
```

Covered suites:
- `LocalApiServerTest`: End-to-end HTTP/1.1 + RFC 6455 WebSocket tests using `OkHttpClient` against `LocalApiServer` on `127.0.0.1` (auth enforcement, oversized payload 413, rate limit 429, emergency stop 423, sensitive action 202 + approval, WebSocket event stream).
- `ExampleRobolectricTest`: Application context, string resources, `RateLimiter`, `SensitiveActionGuard`, and `TokenManager` constant-time validation.

## 2. Termux Live Device Verification Commands
Once `ACA Control` is running on your Samsung Galaxy F15:

```bash
# 1. Liveness (no auth)
aca-cli health

# 2. Authenticated status & permissions
aca-cli status

# 3. Device hardware, battery, network, sensors
aca-cli device

# 4. Inspect visible UI hierarchy
aca-cli dump

# 5. Find interactive elements & click semantically
aca-cli find "Settings" --by text
aca-cli click "Settings" --by text

# 6. Coordinate tap & scroll
aca-cli tap 540 1200
aca-cli scroll down

# 7. Capture screenshot to Termux file
aca-cli screenshot --out ~/screen.png

# 8. List launchable apps & notifications
aca-cli apps --no-system
aca-cli notifications

# 9. Stream real-time UI & notification events
aca-cli watch
```

## 3. Unverified Without Physical Hardware
Because no physical Samsung Galaxy F15 or ADB emulator is attached in this cloud build environment, the following behaviors require on-device verification after sideloading:
- One UI 7/8 (Android 16) Accessibility Service persistence under Samsung background-app throttling.
- Physical `MediaProjection` status bar chip and hardware buffer capture across screen rotations on Galaxy F15.
- End-to-end `Termux` -> `127.0.0.1:8765` -> `Rust MCP` latency and gesture completion timing in live third-party apps.
