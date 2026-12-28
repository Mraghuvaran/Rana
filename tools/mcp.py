#!/usr/bin/env python3
"""Minimal MCP client for the on-device Pulse bridge.

Usage:
  tools/mcp.py device_state
  tools/mcp.py agent_run "Check my battery" [--timeout 45]
  tools/mcp.py agent_confirm
  tools/mcp.py ui_tree

Requires: adb forward tcp:8765 tcp:8765 (the script sets it up itself).

With several devices attached, target one explicitly:
  ANDROID_SERIAL=<device-serial> PULSE_MCP_PORT=8766 tools/mcp.py device_state
(ANDROID_SERIAL is adb's own convention; PULSE_MCP_PORT is the *host* side of
the forward, which must differ per device since they all listen on device:8765.)
"""
import json
import shutil
import subprocess
import sys
import time
import urllib.request
import os

# Host side of the forward. Must be unique per attached device.
HOST_PORT = int(os.environ.get("PULSE_MCP_PORT", "8765"))
# adb's standard serial variable — honoured so the harness targets one device.
SERIAL = os.environ.get("ANDROID_SERIAL") or None

HOST = f"http://127.0.0.1:{HOST_PORT}/mcp"
# Benchmark tool calls legitimately run for minutes (model loads + dozens of
# inferences on a phone). Default stays at 180 s for normal tools; raise it with
# PULSE_RPC_TIMEOUT for bench_models.
RPC_TIMEOUT = int(os.environ.get("PULSE_RPC_TIMEOUT", "180"))
ADB = os.environ.get("ADB") or (
    os.path.expanduser("~/Android/Sdk/platform-tools/adb")
    if os.path.exists(os.path.expanduser("~/Android/Sdk/platform-tools/adb"))
    else (shutil.which("adb") or "adb")
)


def _adb(*args):
    """adb, pinned to the selected serial so a second device is not an error."""
    cmd = [ADB] + (["-s", SERIAL] if SERIAL else []) + list(args)
    return subprocess.run(cmd, check=False, capture_output=True)


def ensure_forward():
    try:
        urllib.request.urlopen(f"http://127.0.0.1:{HOST_PORT}/health", timeout=3)
        return
    except Exception:
        pass
    _adb("forward", f"tcp:{HOST_PORT}", "tcp:8765")


def rpc(payload, expect_json=True):
    body = json.dumps(payload).encode()
    req = urllib.request.Request(
        HOST, data=body, method="POST",
        headers={"Content-Type": "application/json",
                 "Accept": "application/json, text/event-stream"})
    with urllib.request.urlopen(req, timeout=RPC_TIMEOUT) as resp:
        raw = resp.read().decode()
        if not raw.strip():
            return None
        return json.loads(raw)


_session = None


def notify(method, params=None):
    global _session
    msg = {"jsonrpc": "2.0", "method": method}
    if params is not None:
        msg["params"] = params
    rpc(msg)


def call_tool(name, args=None, timeout=180):
    global _session
    req = {"jsonrpc": "2.0", "id": int(time.time() * 1000) % 100000,
           "method": "tools/call",
           "params": {"name": name, "arguments": args or {}}}
    resp = rpc(req)
    if resp is None:
        return None
    if "error" in resp:
        return {"_rpc_error": resp["error"]}
    result = resp.get("result", {})
    out = {"isError": result.get("isError", False), "text": ""}
    for c in result.get("content", []):
        if c.get("type") == "text":
            out["text"] += c.get("text", "")
    return out


def main():
    ensure_forward()
    # Handshake (idempotent — the bridge is stateless about sessions).
    rpc({"jsonrpc": "2.0", "id": 0, "method": "initialize",
         "params": {"protocolVersion": "2025-06-18", "capabilities": {},
                    "clientInfo": {"name": "pulse-e2e", "version": "1"}}})
    notify("notifications/initialized")

    if len(sys.argv) < 2:
        print("usage: mcp.py <tool> [json-args]", file=sys.stderr)
        sys.exit(2)

    tool = sys.argv[1]
    if tool == "tools/list":
        resp = rpc({"jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {}})
        print(json.dumps([t["name"] for t in resp["result"]["tools"]], indent=2))
        return

    args = {}
    if len(sys.argv) > 2:
        if sys.argv[2].startswith("{"):
            args = json.loads(sys.argv[2])
        elif tool == "agent_run":
            args = {"prompt": sys.argv[2]}
            for i, a in enumerate(sys.argv[3:], start=3):
                if a == "--timeout" and i + 1 <= len(sys.argv) - 1:
                    args["timeout_ms"] = int(sys.argv[i + 1])
        elif tool in ("ui_tap", "ui_swipe", "ui_type", "ui_action", "app_launch"):
            args = json.loads(sys.argv[2]) if sys.argv[2].startswith("{") else \
                ({"text": sys.argv[2]} if tool == "ui_type" else
                 {"action": sys.argv[2]} if tool == "ui_action" else
                 {"name": sys.argv[2]} if tool == "app_launch" else {})
        else:
            args = {}

    result = call_tool(tool, args)
    if result is None:
        print("(empty response)")
        return
    if result.get("_rpc_error"):
        print("RPC ERROR:", json.dumps(result["_rpc_error"]))
        sys.exit(1)
    print(result["text"])
    if result["isError"]:
        sys.exit(3)


if __name__ == "__main__":
    main()
