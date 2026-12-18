#!/usr/bin/env python3
"""ACA tool for the Termux Rust MCP server.

The MCP server runs this as a plugin. The call input arrives as JSON in the
PLUGIN_ARGS environment variable:

    {"args": ["status"]}
    {"args": ["click", "Wi-Fi", "--by", "text"]}
    {"args": ["swipe", "540", "1800", "540", "600"]}
    {"args": ["help"]}

`args` is exactly what you would type after `aca-cli` in Termux. The ACA
Android app does the actual tapping, typing and reading, and everything goes
over 127.0.0.1 with the Bearer token from ~/.config/aca/config.json.
"""
import json
import os
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
MAX_OUT = 8000
BLOCKED = {"watch"}  # streams forever; not usable as a one-shot tool call


def find_cli():
    for p in (HERE / "aca_client.py", Path(os.environ.get("PREFIX", "")) / "bin" / "aca-cli"):
        if p.is_file():
            return str(p)
    return None


def main():
    try:
        a = json.loads(os.environ.get("PLUGIN_ARGS") or "{}")
    except json.JSONDecodeError as exc:
        print(json.dumps({"success": False, "message": f"bad PLUGIN_ARGS: {exc}"}))
        return 1
    args = a.get("args")
    if isinstance(args, str):
        args = args.split()
    if not args:
        args = ["status"]
    args = [str(x) for x in args]
    if args[0] in BLOCKED:
        print(json.dumps({"success": False, "message": f"'{args[0]}' is a live stream; run it in Termux with job_start instead."}))
        return 1
    if args[0] == "help":
        args = ["--help"]
    cli = find_cli()
    if not cli:
        print(json.dumps({"success": False, "message": "aca_client.py / aca-cli not found. Run termux/install.sh from the ACA repo."}))
        return 1
    try:
        r = subprocess.run([sys.executable, cli] + args, capture_output=True, text=True, timeout=60)
    except subprocess.TimeoutExpired:
        print(json.dumps({"success": False, "status": "failed", "message": "aca-cli timed out after 60s"}))
        return 1
    out = (r.stdout or "") + (r.stderr or "")
    if len(out) > MAX_OUT:
        out = out[:MAX_OUT] + f"\n...[truncated {len(out) - MAX_OUT} chars; use screenshot --out FILE for big images]"
    print(out.strip())
    return r.returncode


if __name__ == "__main__":
    sys.exit(main())
