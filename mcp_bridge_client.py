#!/usr/bin/env python3
"""Stdio MCP proxy forwarding JSON-RPC requests to the Android A11y MCP APK over HTTPS/Tailscale Funnel."""

from __future__ import annotations

import json
import os
import sys
import urllib.error
import urllib.request


def pair_with_otp(base_url: str, otp: str) -> str:
    req = urllib.request.Request(
        f"{base_url.rstrip('/')}/auth/pair",
        data=json.dumps({"otp": otp}).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=15) as resp:
        data = json.loads(resp.read().decode("utf-8"))
        return data["token"]


def main() -> int:
    base_url = os.environ.get("A11Y_MCP_URL", "http://127.0.0.1:8765").rstrip("/")
    token = os.environ.get("A11Y_MCP_TOKEN", "").strip()
    otp = os.environ.get("A11Y_MCP_OTP", "").strip()

    if not token and otp:
        token = pair_with_otp(base_url, otp)

    if not token:
        sys.stderr.write("Set A11Y_MCP_TOKEN or A11Y_MCP_OTP before starting.\n")
        return 1

    for raw in sys.stdin:
        line = raw.strip()
        if not line:
            continue
        req = urllib.request.Request(
            f"{base_url}/mcp",
            data=line.encode("utf-8"),
            headers={
                "Content-Type": "application/json",
                "Authorization": f"Bearer {token}",
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                if resp.status == 204:
                    continue
                sys.stdout.write(resp.read().decode("utf-8") + "\n")
                sys.stdout.flush()
        except urllib.error.HTTPError as exc:
            err_body = exc.read().decode("utf-8", errors="replace")
            sys.stderr.write(f"HTTP {exc.code}: {err_body}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
