#!/usr/bin/env python3
"""On-device benchmark and behaviour harness for Pulse's System 1 model (Laya).

Drives the *real* on-device brain through the app's own debug MCP bridge, so what is
measured is what a step really costs: accessibility read, state build, tokenizer,
ONNX Runtime inference — plus what the model actually decides, scored against the
accessibility tree captured at that instant.

Why scoring exists at all: a decision only counts if it names or hits a real interactive
control that answers the goal. Every wrong answer observed while building this was found
by that check and not by reading logs — including one where the model's target was not in
its input at all, and one where a non-clickable hint sentence was chosen at 0.9 confidence.

Examples
--------
    # one screen, scored, with per-decision timings for every staged model
    tools/bench/bench_laya.py compare --goal "Turn on Wi-Fi" \
        --expect "Wi-Fi" --expect "Off" --id wifi_on

    # timings only, one model, 4 threads
    tools/bench/bench_laya.py laya --goal "Turn on Wi-Fi" \
        --models laya_int8.onnx --threads 4 --runs 5

    # save a screenshot plus its element tree without running anything
    tools/bench/bench_laya.py capture --id wifi_on

Results append to .bench/out/bench_results.json.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
TOOLS = os.path.dirname(HERE)
REPO = os.path.dirname(TOOLS)
sys.path.insert(0, TOOLS)

import mcp  # noqa: E402  (sibling dev tool: adb + MCP JSON-RPC plumbing)

ADB = mcp.ADB
SERIAL = mcp.SERIAL
OUT_DIR = os.path.join(REPO, ".bench", "out")
SHOT_DIR = os.path.join(OUT_DIR, "shots")
RESULTS = os.path.join(OUT_DIR, "bench_results.json")

ELEMENT_RE = re.compile(
    r"^(?P<cls>\S+?)(?P<clickable> clickable)? "
    r"\[(?P<l>-?\d+),(?P<t>-?\d+)\]\[(?P<r>-?\d+),(?P<b>-?\d+)\]"
    r"(?:\s{2}(?P<label>.*))?$"
)


# --------------------------------------------------------------------- adb / rpc

def adb(*args: str, binary: bool = False):
    cmd = [ADB] + (["-s", SERIAL] if SERIAL else []) + list(args)
    out = subprocess.run(cmd, check=False, capture_output=True)
    return out.stdout if binary else out.stdout.decode("utf-8", "replace")


def screen_size() -> tuple[int, int]:
    """Physical screen size, as the display itself reports it (not a guess)."""
    dump = adb("shell", "wm", "size")
    m = re.search(r"(\d+)x(\d+)", dump)
    if not m:
        raise SystemExit(f"Could not read screen size: {dump!r}")
    return int(m.group(1)), int(m.group(2))


def screenshot(path: str) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    data = adb("exec-out", "screencap", "-p", binary=True)
    if len(data) < 1000:
        raise SystemExit("screencap returned nothing — is the screen on and unlocked?")
    with open(path, "wb") as f:
        f.write(data)


def ui_elements() -> list[dict]:
    """Accessibility elements of the foreground window, with bounds: the ground truth."""
    text = mcp.call_tool("ui_tree") or {}
    elements = []
    for line in (text.get("text") or "").splitlines():
        m = ELEMENT_RE.match(line.strip())
        if not m:
            continue
        g = m.groupdict()
        elements.append({
            "class": g["cls"],
            "label": (g["label"] or "").strip(),
            "clickable": bool(g["clickable"]),
            "bounds": [int(g["l"]), int(g["t"]), int(g["r"]), int(g["b"])],
        })
    return elements


def label_matches(label: str, expectations: list[str]) -> bool:
    """Word-boundary match, case-insensitive.

    Substring matching was too generous: on the Wi-Fi screen the hint text
    "To see available networks, turn on Wi-Fi." contains "Wi-Fi", so a model that
    tapped that non-interactive sentence was scored as correct.
    """
    if not label:
        return False
    low = label.lower()
    for x in expectations:
        x = (x or "").strip().lower()
        if not x:
            continue
        if re.search(r"(?<![a-z0-9])" + re.escape(x) + r"(?![a-z0-9])", low):
            return True
    return False


def is_actionable(element: dict) -> bool:
    """Whether a tap on this element could plausibly do something."""
    cls = element.get("class", "")
    return bool(element.get("clickable")) or cls in (
        "Switch", "CheckBox", "ToggleButton", "RadioButton", "EditText", "AutoCompleteTextView"
    )


def score_laya(report: dict, expectations: list[str]) -> dict:
    """Resolves the model's decision to the element it names, then judges that element."""
    if report.get("error"):
        return {"verdict": "ERROR", "reason": report["error"]}
    results = report.get("results") or []
    if not results:
        return {"verdict": "ERROR", "reason": "bench report had no results"}
    out = []
    for r in results:
        model = r.get("model")
        if r.get("error"):
            out.append({"model": model, "verdict": "ERROR", "reason": r["error"]})
            continue
        decisions = r.get("decisions") or []
        if not decisions:
            out.append({"model": model, "verdict": "ERROR", "reason": "no decision recorded"})
            continue
        d = decisions[0]
        action = d.get("action") or ""
        target = d.get("target") or ""
        mapped = next((e for e in (report.get("state_elements") or []) if e.get("id") == target), None)

        if action in ("task_complete", "escalate_human"):
            out.append({"model": model, "verdict": "FAIL",
                        "reason": f"{action}: no action taken", "decision": d})
            continue
        if mapped is None:
            out.append({"model": model, "verdict": "FAIL",
                        "reason": f"{action} → {target} (not an element in its own state)",
                        "decision": d})
            continue
        if not label_matches(mapped.get("label", ""), expectations):
            out.append({"model": model, "verdict": "FAIL",
                        "reason": f"{action} → {mapped['id']} {mapped.get('label')!r} (wrong control)",
                        "decision": d, "element": mapped})
            continue
        if action in ("tap", "click", "long_press") and not (
            mapped.get("clickable") or mapped.get("checkable")
        ):
            out.append({"model": model, "verdict": "FAIL",
                        "reason": f"{action} → {mapped['id']} {mapped.get('label')!r} is not interactive",
                        "decision": d, "element": mapped})
            continue
        out.append({"model": model, "verdict": "PASS",
                    "reason": f"{action} → {mapped['id']} {mapped.get('label')!r}",
                    "decision": d, "element": mapped})
    return {"verdicts": out}


def laya_decision(goal: str, threads: list[int], runs: int, models: list[str]) -> dict:
    """Runs the in-app benchmark over the MCP bridge and returns its report."""
    args = {"threads": threads, "runs": runs, "warmup": 1, "goal": goal}
    if models:
        args["models"] = models
    os.environ.setdefault("PULSE_RPC_TIMEOUT", "1800")
    res = mcp.call_tool("bench_models", args)
    if not res:
        return {"error": "no response from the app bridge"}
    if res.get("isError"):
        return {"error": (res.get("text") or "")[:400]}
    try:
        return json.loads(res["text"])
    except json.JSONDecodeError:
        return {"error": f"unparseable bench report: {res['text'][:200]}"}


# ---------------------------------------------------------------------- commands

def cmd_capture(args) -> int:
    os.makedirs(SHOT_DIR, exist_ok=True)
    w, h = screen_size()
    img = os.path.join(SHOT_DIR, f"{args.id}.png")
    screenshot(img)
    elements = ui_elements()
    with open(os.path.join(SHOT_DIR, f"{args.id}.tree.json"), "w") as f:
        json.dump({"screen": [w, h], "elements": elements}, f, indent=2)
    print(f"{args.id}: {w}x{h}, {len(elements)} elements, image {img}")
    return 0


def cmd_compare(args) -> int:
    expectations = args.expect or [args.goal]
    os.makedirs(SHOT_DIR, exist_ok=True)
    image = args.image or os.path.join(SHOT_DIR, f"{args.id or 'live'}.png")
    screenshot(image)
    w, h = screen_size()
    elements = ui_elements()
    print(f"captured {image} at {time.strftime('%H:%M:%S')} ({w}x{h}, {len(elements)} elements)")

    report = laya_decision(args.goal, args.threads, args.runs, args.models)
    scored = score_laya(report, expectations)
    for v in scored.get("verdicts", []):
        r = next((x for x in (report.get("results") or []) if x.get("model") == v["model"]), {})
        t = r.get("total_ms") or {}
        print(f"  {v['model']:28s} p50={t.get('p50')}ms  {v['verdict']}: {v['reason'][:80]}")
    if scored.get("verdict") == "ERROR":
        print("  error:", scored.get("reason"))
        return 2

    record = {
        "id": args.id or "live", "goal": args.goal, "screen": [w, h],
        "tree": elements, "timestamp": time.strftime("%Y-%m-%d %H:%M:%S"),
        "laya": {"report": report, "verdicts": scored.get("verdicts", [])},
    }
    _append_result(record)
    return 0


def cmd_laya(args) -> int:
    report = laya_decision(args.goal, args.threads, args.runs, args.models)
    if report.get("error"):
        print("error:", report["error"], file=sys.stderr)
        return 2
    print(f"state: {report.get('state_source')} ({report.get('state_chars')} chars) "
          f"overhead={report.get('planner_overhead_ms')}ms "
          f"selected={report.get('selected_by_planner')}")
    for r in report.get("results", []):
        if r.get("error"):
            print(f"{r['model']}: ERROR {r['error']}")
            continue
        t = r["total_ms"]
        d = (r.get("decisions") or [{}])[0]
        print(f"{r['model']:28s} load={r['load_ms']}ms total p50={t['p50']}ms p90={t['p90']}ms "
              f"inference p50={r['inference_ms']['p50']}ms tokenize p50={r['tokenize_ms']['p50']}ms "
              f"→ {d.get('action')} {d.get('target')}")
    return 0


def _append_result(record: dict) -> None:
    os.makedirs(OUT_DIR, exist_ok=True)
    data = []
    if os.path.exists(RESULTS):
        try:
            with open(RESULTS) as f:
                data = json.load(f)
        except json.JSONDecodeError:
            data = []
    data.append(record)
    with open(RESULTS, "w") as f:
        json.dump(data, f, indent=2)


def main() -> int:
    p = argparse.ArgumentParser(description=__doc__,
                                formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)

    def add_common(sp):
        sp.add_argument("--goal", required=True)
        sp.add_argument("--expect", action="append",
                        help="acceptable label substring (repeatable; defaults to the goal text)")
        sp.add_argument("--runs", type=int, default=1)
        sp.add_argument("--id", help="case id used for the screenshot filename")
        sp.add_argument("--image", help="use an existing screenshot instead of capturing")
        sp.add_argument("--threads", type=int, nargs="+", default=[4])
        sp.add_argument("--models", nargs="*", default=[])

    sp = sub.add_parser("compare", help="capture the live screen, decide, and score the decision")
    add_common(sp)
    sp.set_defaults(func=cmd_compare)

    sp = sub.add_parser("laya", help="timings and decisions only")
    add_common(sp)
    sp.set_defaults(func=cmd_laya)

    sp = sub.add_parser("capture", help="save a screenshot and its element tree")
    sp.add_argument("--id", required=True)
    sp.set_defaults(func=cmd_capture)

    args = p.parse_args()
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
