#!/usr/bin/env python3
"""Print a one-line summary of the agent's live state.

  tools/agent_status.py            single sample
  tools/agent_status.py --watch    print only when the state changes, until terminal
"""
import json
import sys
import time

sys.path.insert(0, __file__.rsplit("/", 1)[0])
from mcp import ensure_forward, rpc, call_tool  # noqa: E402

TERMINAL = {"SUCCESS", "ERROR", "IDLE"}


def snapshot():
    resp = rpc({"jsonrpc": "2.0", "id": 7, "method": "tools/call",
                "params": {"name": "agent_status", "arguments": {}}})
    if not resp or "result" not in resp:
        return None
    text = "".join(c.get("text", "") for c in resp["result"].get("content", []))
    return json.loads(text)


def summary(d):
    steps = " ".join("{}:{}".format(s["index"], s["state"]) for s in d.get("steps", []))
    conf = "ASKING" if d.get("confirmation") else "-"
    return "{:<22} engine={:<9} {} conf={}".format(
        d.get("state", "?"), d.get("engine_status", "?"), steps, conf)


def main():
    ensure_forward()
    rpc({"jsonrpc": "2.0", "id": 0, "method": "initialize",
         "params": {"protocolVersion": "2025-06-18", "capabilities": {},
                    "clientInfo": {"name": "pulse-e2e", "version": "1"}}})

    if "--watch" not in sys.argv:
        d = snapshot()
        print(summary(d) if d else "(no response)")
        if d:
            print("  status :", d.get("status_message"))
            for s in d.get("steps", []):
                print("  {:>2}. [{}] {}{}".format(
                    s["index"], s["state"], s["title"],
                    "" if not s.get("detail") else "  -> " + s["detail"]))
            if d.get("confirmation"):
                print("  confirmation:", json.dumps(d["confirmation"]))
        return

    last = None
    started = time.time()
    quiet = 0
    while time.time() - started < 300:
        d = snapshot()
        if d:
            line = summary(d)
            if line != last:
                print("{:8.2f}  {}".format(time.time() - started, line), flush=True)
                last = line
                quiet = 0
            else:
                quiet += 1
            # Stop once we have seen a terminal state and it held for ~1s.
            if d.get("state") in TERMINAL and quiet > 3:
                break
        time.sleep(0.3)


if __name__ == "__main__":
    main()
