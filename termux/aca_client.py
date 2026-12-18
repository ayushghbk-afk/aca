#!/usr/bin/env python3
"""
Android Control API (ACA) - Standalone Termux CLI & Python Client.

Zero third-party Python dependencies required (standard library only).
Communicates strictly with the ACA Android app over 127.0.0.1.
Designed for both direct CLI testing and invocation by an existing Rust MCP server.
"""

import argparse
import base64
import hashlib
import http.client
import json
import os
import socket
import struct
import sys
import time
import urllib.parse
from pathlib import Path
from typing import Any, Dict, Optional, Tuple


DEFAULT_CONFIG_PATH = Path.home() / ".config" / "aca" / "config.json"
DEFAULT_URL = "http://127.0.0.1:8765"


def load_config(config_path: Optional[str] = None) -> Dict[str, Any]:
    path = Path(config_path) if config_path else DEFAULT_CONFIG_PATH
    cfg: Dict[str, Any] = {
        "url": DEFAULT_URL,
        "token": "",
        "timeout_sec": 15.0,
        "client_id": "termux-aca-cli",
    }
    if path.exists():
        try:
            with path.open("r", encoding="utf-8") as f:
                loaded = json.load(f)
            if isinstance(loaded, dict):
                cfg.update(loaded)
        except Exception as exc:
            print(
                json.dumps(
                    {
                        "success": False,
                        "action": "load_config",
                        "status": "failed",
                        "message": f"Failed to read config {path}: {exc}",
                    }
                ),
                file=sys.stderr,
            )
    if os.environ.get("ACA_URL"):
        cfg["url"] = os.environ["ACA_URL"]
    if os.environ.get("ACA_TOKEN"):
        cfg["token"] = os.environ["ACA_TOKEN"]
    if os.environ.get("ACA_TIMEOUT"):
        cfg["timeout_sec"] = float(os.environ["ACA_TIMEOUT"])
    return cfg


class AcaClient:
    def __init__(
        self,
        base_url: str = DEFAULT_URL,
        token: str = "",
        timeout_sec: float = 15.0,
        client_id: str = "termux-aca-cli",
    ) -> None:
        parsed = urllib.parse.urlparse(base_url)
        if parsed.hostname not in ("127.0.0.1", "localhost"):
            raise ValueError(
                f"Refusing non-localhost ACA URL '{base_url}'. Only 127.0.0.1/localhost is permitted."
            )
        self.host = parsed.hostname
        self.port = parsed.port or 8765
        self.token = token
        self.timeout_sec = timeout_sec
        self.client_id = client_id

    def request(
        self,
        method: str,
        path: str,
        body: Optional[Dict[str, Any]] = None,
        retries: int = 2,
        retry_delay: float = 0.75,
        auth_required: bool = True,
    ) -> Tuple[int, Dict[str, Any]]:
        headers = {
            "Accept": "application/json",
            "User-Agent": "termux-aca-cli/1.0",
            "X-Client-Id": self.client_id,
        }
        if auth_required:
            if not self.token:
                return (
                    401,
                    {
                        "success": False,
                        "action": "auth",
                        "status": "failed",
                        "message": "ACA_TOKEN is not configured. Copy token from ACA Control Settings.",
                        "error_code": "missing_token",
                    },
                )
            headers["Authorization"] = f"Bearer {self.token}"

        payload_bytes: Optional[bytes] = None
        if body is not None:
            payload_bytes = json.dumps(body).encode("utf-8")
            headers["Content-Type"] = "application/json; charset=utf-8"
            headers["Content-Length"] = str(len(payload_bytes))

        last_err: Optional[Exception] = None
        for attempt in range(retries + 1):
            conn: Optional[http.client.HTTPConnection] = None
            try:
                conn = http.client.HTTPConnection(
                    self.host, self.port, timeout=self.timeout_sec
                )
                conn.request(method.upper(), path, body=payload_bytes, headers=headers)
                resp = conn.getresponse()
                raw = resp.read().decode("utf-8", errors="replace")
                try:
                    data = json.loads(raw) if raw else {}
                except json.JSONDecodeError:
                    data = {
                        "success": False,
                        "action": "parse_response",
                        "status": "failed",
                        "message": f"Non-JSON response from server: {raw[:200]}",
                    }
                return resp.status, data
            except (ConnectionRefusedError, TimeoutError, socket.timeout, OSError) as exc:
                last_err = exc
                if attempt < retries:
                    time.sleep(retry_delay * (attempt + 1))
            finally:
                if conn is not None:
                    try:
                        conn.close()
                    except Exception:
                        pass

        return (
            503,
            {
                "success": False,
                "action": "connect",
                "status": "service_disconnected",
                "message": f"Unable to reach ACA server at {self.host}:{self.port}: {last_err}",
                "error_code": "connection_failed",
            },
        )

    def wait_until_ready(self, timeout_sec: float = 30.0) -> Tuple[int, Dict[str, Any]]:
        deadline = time.time() + timeout_sec
        while True:
            code, data = self.request(
                "GET", "/api/v1/health", retries=0, auth_required=False
            )
            if code == 200 and data.get("ok"):
                return code, data
            if time.time() >= deadline:
                return code, data
            time.sleep(1.0)

    def watch_events(self, reconnect: bool = True) -> None:
        """Connects to RFC 6455 WebSocket /api/v1/events and streams JSON lines."""
        while True:
            sock: Optional[socket.socket] = None
            try:
                sock = socket.create_connection((self.host, self.port), timeout=15.0)
                ws_key = base64.b64encode(os.urandom(16)).decode("ascii")
                handshake = (
                    f"GET /api/v1/events HTTP/1.1\r\n"
                    f"Host: {self.host}:{self.port}\r\n"
                    f"Upgrade: websocket\r\n"
                    f"Connection: Upgrade\r\n"
                    f"Authorization: Bearer {self.token}\r\n"
                    f"Sec-WebSocket-Key: {ws_key}\r\n"
                    f"Sec-WebSocket-Version: 13\r\n"
                    f"User-Agent: termux-aca-cli/1.0\r\n\r\n"
                )
                sock.sendall(handshake.encode("ascii"))
                buf = b""
                while b"\r\n\r\n" not in buf:
                    chunk = sock.recv(4096)
                    if not chunk:
                        raise ConnectionError("EOF during WebSocket handshake")
                    buf += chunk
                header_part, remainder = buf.split(b"\r\n\r\n", 1)
                if b"101 Switching Protocols" not in header_part:
                    raise ConnectionError(
                        f"WebSocket rejected: {header_part.decode('ascii', errors='replace')}"
                    )
                expected_accept = base64.b64encode(
                    hashlib.sha1(
                        (ws_key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode("ascii")
                    ).digest()
                ).decode("ascii")
                if expected_accept.encode("ascii") not in header_part:
                    raise ConnectionError("Invalid Sec-WebSocket-Accept")

                sock.settimeout(None)
                stream = _BufferedSocket(sock, remainder)
                while True:
                    opcode, payload = _read_ws_frame(stream)
                    if opcode == 0x8:
                        break
                    if opcode == 0x9:
                        _send_ws_frame(sock, 0xA, payload)
                        continue
                    if opcode == 0x1:
                        print(payload.decode("utf-8", errors="replace"), flush=True)
            except KeyboardInterrupt:
                break
            except Exception as exc:
                print(
                    json.dumps(
                        {
                            "event": "client_disconnected",
                            "message": str(exc),
                        }
                    ),
                    file=sys.stderr,
                    flush=True,
                )
                if not reconnect:
                    break
                time.sleep(2.0)
            finally:
                if sock is not None:
                    try:
                        sock.close()
                    except Exception:
                        pass


class _BufferedSocket:
    def __init__(self, sock: socket.socket, initial: bytes) -> None:
        self.sock = sock
        self.buf = bytearray(initial)

    def read_exact(self, n: int) -> bytes:
        while len(self.buf) < n:
            chunk = self.sock.recv(max(4096, n - len(self.buf)))
            if not chunk:
                raise EOFError("WebSocket closed")
            self.buf.extend(chunk)
        out = bytes(self.buf[:n])
        del self.buf[:n]
        return out


def _read_ws_frame(stream: _BufferedSocket) -> Tuple[int, bytes]:
    b1, b2 = stream.read_exact(2)
    opcode = b1 & 0x0F
    masked = (b2 & 0x80) != 0
    length = b2 & 0x7F
    if length == 126:
        length = struct.unpack("!H", stream.read_exact(2))[0]
    elif length == 127:
        length = struct.unpack("!Q", stream.read_exact(8))[0]
    mask = stream.read_exact(4) if masked else b""
    payload = bytearray(stream.read_exact(length))
    if masked:
        for i in range(length):
            payload[i] ^= mask[i % 4]
    return opcode, bytes(payload)


def _send_ws_frame(sock: socket.socket, opcode: int, payload: bytes) -> None:
    mask = os.urandom(4)
    header = bytearray([0x80 | (opcode & 0x0F)])
    n = len(payload)
    if n <= 125:
        header.append(0x80 | n)
    elif n <= 65535:
        header.append(0x80 | 126)
        header.extend(struct.pack("!H", n))
    else:
        header.append(0x80 | 127)
        header.extend(struct.pack("!Q", n))
    header.extend(mask)
    masked = bytes(payload[i] ^ mask[i % 4] for i in range(n))
    sock.sendall(bytes(header) + masked)


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(description="Android Control API (ACA) Termux CLI")
    p.add_argument("--config", help="Path to config.json", default=None)
    p.add_argument("--url", help="Override ACA URL (localhost only)", default=None)
    p.add_argument("--token", help="Override Bearer token", default=None)
    p.add_argument("--wait-ready", action="store_true", help="Wait for ACA health before running")
    sub = p.add_subparsers(dest="cmd", required=True)

    sub.add_parser("health")
    sub.add_parser("status")
    sub.add_parser("device")
    sub.add_parser("dump")

    f_p = sub.add_parser("find")
    f_p.add_argument("query")
    f_p.add_argument("--by", default="any")
    f_p.add_argument("--exact", action="store_true")

    ss_p = sub.add_parser("screenshot")
    ss_p.add_argument("--out", help="Optional PNG output file path", default=None)

    tap_p = sub.add_parser("tap")
    tap_p.add_argument("x", type=int)
    tap_p.add_argument("y", type=int)
    tap_p.add_argument("--sensitive", action="store_true")

    lp_p = sub.add_parser("long-press")
    lp_p.add_argument("x", type=int)
    lp_p.add_argument("y", type=int)
    lp_p.add_argument("--duration", type=int, default=650)

    sw_p = sub.add_parser("swipe")
    sw_p.add_argument("x1", type=int)
    sw_p.add_argument("y1", type=int)
    sw_p.add_argument("x2", type=int)
    sw_p.add_argument("y2", type=int)
    sw_p.add_argument("--duration", type=int, default=320)

    sc_p = sub.add_parser("scroll")
    sc_p.add_argument("direction", choices=["up", "down", "left", "right"])
    sc_p.add_argument("--id", dest="identifier", default="")
    sc_p.add_argument("--mode", default="auto", choices=["auto", "semantic", "gesture"])

    cl_p = sub.add_parser("click")
    cl_p.add_argument("identifier")
    cl_p.add_argument("--by", default="any")
    cl_p.add_argument("--long-press", action="store_true")
    cl_p.add_argument("--sensitive", action="store_true")

    ty_p = sub.add_parser("type")
    ty_p.add_argument("text")
    ty_p.add_argument("--id", dest="identifier", default="")
    ty_p.add_argument("--by", default="any")

    sy_p = sub.add_parser("system")
    sy_p.add_argument(
        "action",
        choices=[
            "back",
            "home",
            "recents",
            "notifications",
            "quick_settings",
            "settings",
            "wifi_settings",
            "bluetooth_settings",
            "app_settings",
        ],
    )
    sy_p.add_argument("--package", default="")

    apps_p = sub.add_parser("apps")
    apps_p.add_argument("--no-system", action="store_true")

    meta_p = sub.add_parser("app-info")
    meta_p.add_argument("package_name")

    la_p = sub.add_parser("launch")
    la_p.add_argument("package_name")

    sw_app = sub.add_parser("switch")
    sw_app.add_argument("package_name", nargs="?", default="")

    sub.add_parser("notifications")

    dn_p = sub.add_parser("dismiss-notif")
    dn_p.add_argument("key")

    on_p = sub.add_parser("open-notif")
    on_p.add_argument("key")

    sub.add_parser("folders")

    ls_p = sub.add_parser("ls")
    ls_p.add_argument("tree_uri")
    ls_p.add_argument("--path", default="")

    rd_p = sub.add_parser("read")
    rd_p.add_argument("tree_uri")
    rd_p.add_argument("path")
    rd_p.add_argument("--encoding", default="utf8", choices=["utf8", "base64"])

    wr_p = sub.add_parser("write")
    wr_p.add_argument("tree_uri")
    wr_p.add_argument("path")
    wr_p.add_argument("content")
    wr_p.add_argument("--mime", default="text/plain")
    wr_p.add_argument("--encoding", default="utf8", choices=["utf8", "base64"])

    mk_p = sub.add_parser("mkdir")
    mk_p.add_argument("tree_uri")
    mk_p.add_argument("path")

    dl_p = sub.add_parser("delete")
    dl_p.add_argument("tree_uri")
    dl_p.add_argument("path")
    dl_p.add_argument("--wait", action="store_true")

    cf_p = sub.add_parser("confirm-status")
    cf_p.add_argument("confirmation_id")

    es_p = sub.add_parser("emergency-stop")
    es_p.add_argument("--reason", default="Triggered from Termux CLI")

    w_p = sub.add_parser("watch")
    w_p.add_argument("--no-reconnect", action="store_true")

    return p


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()
    cfg = load_config(args.config)
    client = AcaClient(
        base_url=args.url or cfg["url"],
        token=args.token if args.token is not None else cfg["token"],
        timeout_sec=float(cfg.get("timeout_sec", 15.0)),
        client_id=str(cfg.get("client_id", "termux-aca-cli")),
    )

    if args.wait_ready:
        h_code, h_data = client.wait_until_ready()
        if h_code != 200:
            print(json.dumps(h_data, indent=2))
            return 1

    cmd = args.cmd
    if cmd == "watch":
        client.watch_events(reconnect=not args.no_reconnect)
        return 0

    if cmd == "health":
        code, data = client.request("GET", "/api/v1/health", auth_required=False)
    elif cmd == "status":
        code, data = client.request("GET", "/api/v1/status")
    elif cmd == "device":
        code, data = client.request("GET", "/api/v1/device/info")
    elif cmd == "dump":
        code, data = client.request("GET", "/api/v1/screen/dump")
    elif cmd == "find":
        code, data = client.request(
            "POST",
            "/api/v1/screen/find",
            {"query": args.query, "by": args.by, "exact": args.exact},
        )
    elif cmd == "screenshot":
        code, data = client.request("GET", "/api/v1/screen/screenshot?include_base64=true")
        if code == 200 and args.out and data.get("data", {}).get("image_base64"):
            raw_png = base64.b64decode(data["data"]["image_base64"])
            Path(args.out).write_bytes(raw_png)
            data["data"]["saved_to"] = args.out
            data["data"]["image_base64"] = f"<saved {len(raw_png)} bytes to {args.out}>"
    elif cmd == "tap":
        code, data = client.request(
            "POST",
            "/api/v1/touch/tap",
            {"x": args.x, "y": args.y, "sensitive": args.sensitive},
        )
    elif cmd == "long-press":
        code, data = client.request(
            "POST",
            "/api/v1/touch/long_press",
            {"x": args.x, "y": args.y, "duration_ms": args.duration},
        )
    elif cmd == "swipe":
        code, data = client.request(
            "POST",
            "/api/v1/touch/swipe",
            {
                "x1": args.x1,
                "y1": args.y1,
                "x2": args.x2,
                "y2": args.y2,
                "duration_ms": args.duration,
            },
        )
    elif cmd == "scroll":
        code, data = client.request(
            "POST",
            "/api/v1/touch/scroll",
            {
                "direction": args.direction,
                "identifier": args.identifier,
                "mode": args.mode,
            },
        )
    elif cmd == "click":
        code, data = client.request(
            "POST",
            "/api/v1/ui/click",
            {
                "identifier": args.identifier,
                "by": args.by,
                "long_press": args.long_press,
                "sensitive": args.sensitive,
            },
        )
    elif cmd == "type":
        code, data = client.request(
            "POST",
            "/api/v1/ui/type",
            {"text": args.text, "identifier": args.identifier, "by": args.by},
        )
    elif cmd == "system":
        code, data = client.request(
            "POST",
            "/api/v1/system/action",
            {"action": args.action, "package_name": args.package},
        )
    elif cmd == "apps":
        include_sys = "false" if args.no_system else "true"
        code, data = client.request("GET", f"/api/v1/apps?include_system={include_sys}")
    elif cmd == "app-info":
        q = urllib.parse.urlencode({"package_name": args.package_name})
        code, data = client.request("GET", f"/api/v1/apps/metadata?{q}")
    elif cmd == "launch":
        code, data = client.request(
            "POST", "/api/v1/apps/launch", {"package_name": args.package_name}
        )
    elif cmd == "switch":
        code, data = client.request(
            "POST", "/api/v1/apps/switch", {"package_name": args.package_name}
        )
    elif cmd == "notifications":
        code, data = client.request("GET", "/api/v1/notifications")
    elif cmd == "dismiss-notif":
        code, data = client.request(
            "POST", "/api/v1/notifications/dismiss", {"key": args.key}
        )
    elif cmd == "open-notif":
        code, data = client.request(
            "POST", "/api/v1/notifications/open", {"key": args.key}
        )
    elif cmd == "folders":
        code, data = client.request("GET", "/api/v1/files/folders")
    elif cmd == "ls":
        code, data = client.request(
            "POST", "/api/v1/files/list", {"tree_uri": args.tree_uri, "path": args.path}
        )
    elif cmd == "read":
        code, data = client.request(
            "POST",
            "/api/v1/files/read",
            {"tree_uri": args.tree_uri, "path": args.path, "encoding": args.encoding},
        )
    elif cmd == "write":
        code, data = client.request(
            "POST",
            "/api/v1/files/write",
            {
                "tree_uri": args.tree_uri,
                "path": args.path,
                "content": args.content,
                "mime_type": args.mime,
                "encoding": args.encoding,
            },
        )
    elif cmd == "mkdir":
        code, data = client.request(
            "POST",
            "/api/v1/files/mkdir",
            {"tree_uri": args.tree_uri, "path": args.path},
        )
    elif cmd == "delete":
        code, data = client.request(
            "POST",
            "/api/v1/files/delete",
            {
                "tree_uri": args.tree_uri,
                "path": args.path,
                "wait_for_confirmation": args.wait,
            },
        )
    elif cmd == "confirm-status":
        code, data = client.request("GET", f"/api/v1/confirmations/{args.confirmation_id}")
    elif cmd == "emergency-stop":
        code, data = client.request(
            "POST", "/api/v1/emergency_stop", {"reason": args.reason}
        )
    else:
        code, data = 400, {"success": False, "message": f"Unknown command: {cmd}"}

    output = {"http_status": code, **data}
    print(json.dumps(output, indent=2))
    return 0 if 200 <= code < 300 else 1


if __name__ == "__main__":
    sys.exit(main())
