#!/usr/bin/env python3
"""Behaviour verification for Pulse's on-device agent, on a real device or an emulator.

Every case drives the app through its debug MCP bridge and then checks the **device's own
state** — `settings get global bluetooth_on`, the keyguard, `dumpsys alarm` — rather than
believing the app's summary. That distinction is the point: the interesting bugs found while
building this were all cases where the app said "Done" and the device disagreed.

What it covers:
  * toggle goals in both directions, including the "already in that state" case, which must
    take no action at all (an earlier build turned Bluetooth *off* when asked to turn it on);
  * a simple tap goal, which must complete;
  * a locked device, which must hand over with its own status rather than a generic failure;
  * a multi-step goal the planner cannot finish, which must fail honestly and change nothing.

Usage:
    tools/bench/verify_behaviour.py                    # the only attached device
    tools/bench/verify_behaviour.py --serial <DEVICE_SERIAL>
    tools/bench/verify_behaviour.py --cases toggle_on,toggle_already_on
    tools/bench/verify_behaviour.py --list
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
sys.path.insert(0, TOOLS)

import mcp  # noqa: E402

ADB = mcp.ADB
REPO = os.path.dirname(TOOLS)
PKG = "com.aistudio.pulseagent.plsjqv"
SERVICE = f"{PKG}/com.example.accessibility.PulseAccessibilityService"
BT_SETTINGS = "android.settings.BLUETOOTH_SETTINGS"


# ------------------------------------------------------------------ device helpers

def adb(*args: str, serial: str | None = None) -> str:
    cmd = [ADB] + (["-s", serial] if serial else []) + list(args)
    return subprocess.run(cmd, check=False, capture_output=True).stdout.decode("utf-8", "replace")


def bluetooth_on(serial: str | None) -> str:
    return adb("shell", "settings", "get", "global", "bluetooth_on", serial=serial).strip()


def set_bluetooth(serial: str | None, on: bool) -> None:
    adb("shell", "svc", "bluetooth", "enable" if on else "disable", serial=serial)
    time.sleep(3)


def open_bluetooth_toggle_screen(serial: str | None) -> None:
    """Settings → Bluetooth, then into the screen that holds the toggle.

    The row to tap and the screen it leads to differ between builds (AOSP lists devices
    first); the toggle screen is the one that exposes a checkable control.
    """
    adb("shell", "am", "start", "-a", BT_SETTINGS, serial=serial)
    time.sleep(4)
    tree = (mcp.call_tool("ui_tree") or {}).get("text", "")
    if "Switch" not in tree:
        # Tap the "Bluetooth" row (first clickable row in the upper half of the screen).
        adb("shell", "input", "tap", "540", "720", serial=serial)
        time.sleep(4)


# Must match OnDeviceSystem1Planner.MODEL_CANDIDATES — best first.
MODEL_CANDIDATES = [
    "laya_int8.onnx", "laya.encoder.int8.256.onnx", "laya.encoder.int8.onnx",
    "laya.static.onnx", "laya.onnx", "laya.static.int8.ptq.onnx", "laya.static.int8.onnx",
]


def preflight(serial) -> bool:
    """Report which on-device model the app will load. A missing model is the most common
    reason a fresh device silently falls back to the network path."""
    files = adb("shell", "ls", f"/sdcard/Android/data/{PKG}/files", serial=serial).split()
    present = [f for f in files if f.endswith(".onnx")]
    chosen = next((c for c in MODEL_CANDIDATES if c in present), None)
    if not present:
        print(f"  ⚠ no ONNX model staged in /sdcard/Android/data/{PKG}/files")
        print("    push one, e.g.:")
        print("    adb push <laya.encoder.int8.256.onnx> "
              f"/sdcard/Android/data/{PKG}/files/laya_int8.onnx")
        return False
    print(f"  model staged: {', '.join(present)}")
    print(f"  planner will load: {chosen}" + ("" if chosen else "  ⚠ none matches the candidate list"))
    return chosen is not None


def agent_run(goal: str, timeout_ms: int = 180_000) -> dict:
    res = mcp.call_tool("agent_run", {"prompt": goal, "timeout_ms": timeout_ms}) or {}
    text = res.get("text") or ""
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        return {"state": "UNPARSEABLE", "status_message": text[:200], "steps": []}


def steps_of(result: dict) -> list[dict]:
    return result.get("steps") or []


# ------------------------------------------------------------------------- the cases

def case_toggle_on(serial):
    """Off → on: must act, and the device must actually be on."""
    set_bluetooth(serial, False)
    open_bluetooth_toggle_screen(serial)
    r = agent_run("Turn on Bluetooth")
    return (
        r.get("state") == "SUCCESS" and bluetooth_on(serial) == "1" and len(steps_of(r)) >= 1,
        f"{r.get('state')} / {r.get('status_message')} | steps={len(steps_of(r))} | bluetooth_on={bluetooth_on(serial)}",
    )


def case_toggle_off(serial):
    """On → off: must act, and the device must actually be off."""
    set_bluetooth(serial, True)
    open_bluetooth_toggle_screen(serial)
    r = agent_run("Turn off Bluetooth")
    return (
        r.get("state") == "SUCCESS" and bluetooth_on(serial) == "0" and len(steps_of(r)) >= 1,
        f"{r.get('state')} / {r.get('status_message')} | steps={len(steps_of(r))} | bluetooth_on={bluetooth_on(serial)}",
    )


def case_already_on(serial):
    """Already on, asked for on: must take NO action and leave it on.

    This is the case an earlier build got backwards — it tapped the toggle and turned
    Bluetooth off while reporting success.
    """
    set_bluetooth(serial, True)
    open_bluetooth_toggle_screen(serial)
    r = agent_run("Turn on Bluetooth")
    return (
        r.get("state") == "SUCCESS" and len(steps_of(r)) == 0 and bluetooth_on(serial) == "1",
        f"{r.get('state')} / {r.get('status_message')} | steps={len(steps_of(r))} | bluetooth_on={bluetooth_on(serial)}",
    )


def case_already_off(serial):
    """Already off, asked for off: same contract in the other direction."""
    set_bluetooth(serial, False)
    open_bluetooth_toggle_screen(serial)
    r = agent_run("Turn off Bluetooth")
    return (
        r.get("state") == "SUCCESS" and len(steps_of(r)) == 0 and bluetooth_on(serial) == "0",
        f"{r.get('state')} / {r.get('status_message')} | steps={len(steps_of(r))} | bluetooth_on={bluetooth_on(serial)}",
    )


def case_simple_tap(serial):
    """A one-tap goal must complete."""
    adb("shell", "am", "start", "-a", "android.intent.action.MAIN",
        "-c", "android.intent.category.APP_CALCULATOR", serial=serial)
    time.sleep(3)
    tree = (mcp.call_tool("ui_tree") or {}).get("text", "")
    if "calculator" not in tree.lower() and "Calculator" not in tree:
        adb("shell", "am", "start", "-n", "com.google.android.deskclock/com.android.deskclock.DeskClock", serial=serial)
        time.sleep(4)
        r = agent_run("Tap Alarm")
    else:
        r = agent_run("Tap Multiplication")
    return (
        r.get("state") == "SUCCESS" and len(steps_of(r)) >= 1,
        f"{r.get('state')} / {r.get('status_message')} | steps={len(steps_of(r))}",
    )


def is_emulator(serial) -> bool:
    return adb("shell", "getprop", "ro.kernel.qemu", serial=serial).strip() == "1"


def case_locked_device(serial):
    """A locked device must hand over with its own status, not a generic failure.

    On an emulator this sets a throwaway PIN so the keyguard actually engages. On a real
    phone it must never touch lock settings — it only sleeps the screen and checks whether
    the keyguard happens to be up; if the device has no lock, the case reports SKIP rather
    than pretending to have tested something.
    """
    emulator = is_emulator(serial)
    if emulator:
        adb("shell", "locksettings", "set-pin", "1234", serial=serial)
    adb("shell", "input", "keyevent", "KEYCODE_SLEEP", serial=serial)
    time.sleep(3)
    keyguard = "keyguardshowing=true" in adb("shell", "dumpsys", "window", serial=serial).lower()
    r = agent_run("Turn on Wi-Fi", timeout_ms=90_000)
    status = (r.get("status_message") or "").lower()
    if emulator:
        adb("shell", "locksettings", "clear", "--old", "1234", serial=serial)
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP", serial=serial)
    adb("shell", "input", "swipe", "540", "1600", "540", "600", serial=serial)
    if not keyguard and not emulator:
        return True, f"SKIP — this phone has no lock engaged ({r.get('state')}: {r.get('status_message')})"
    return (
        "locked" in status or "take over" in status,
        f"{r.get('state')} / {r.get('status_message')}",
    )


def clock_alarm_times(serial) -> set[str]:
    """Times the Clock app is actually showing, read from the accessibility tree.

    Precise where `dumpsys alarm` is not: the emulator's Clock registers nothing with
    AlarmManager, so the only truthful source for "is there a 7:00 alarm" is the screen
    itself. Returns the set of HH:MM strings visible.
    """
    tree = (mcp.call_tool("ui_tree") or {}).get("text", "")
    return set(re.findall(r"\b\d{1,2}:\d{2}\s*(?:AM|PM)?", tree, re.IGNORECASE))


def open_clock_alarms(serial) -> None:
    adb("shell", "am", "start", "-n", "com.google.android.deskclock/com.android.deskclock.DeskClock", serial=serial)
    time.sleep(4)
    mcp.call_tool("ui_action", {"action": "click_text", "text": "Alarm"})
    time.sleep(2)


def case_honest_failure(serial):
    """A goal the planner cannot finish must fail honestly, and must not claim an alarm it
    never set.

    "Set an alarm for 7am" needs several steps; on this Clock the planner does not get there.
    The contract: either it reports ERROR, or it reports SUCCESS *and* a 7:00 alarm is on
    screen. Reporting success with no alarm is the fabricated-success bug, and fails here.
    """
    open_clock_alarms(serial)
    before = clock_alarm_times(serial)
    r = agent_run("Set an alarm for 7am")
    after = clock_alarm_times(serial)
    seven_now = any(t.upper().startswith("7:00") for t in after - before)
    if r.get("state") == "SUCCESS":
        ok = seven_now
        verdict = "SUCCESS with a 7:00 alarm on screen" if ok else "SUCCESS but NO 7:00 alarm — fabricated"
    else:
        ok = not seven_now
        verdict = f"honest failure ({r.get('state')}), no alarm claimed"
    return ok, f"{r.get('state')} / {r.get('status_message')} | {verdict} | before={sorted(before)} after={sorted(after)}"


CASES = {
    "toggle_on": ("off → on must act", case_toggle_on),
    "toggle_off": ("on → off must act", case_toggle_off),
    "already_on": ("already on → no action, stays on", case_already_on),
    "already_off": ("already off → no action, stays off", case_already_off),
    "simple_tap": ("one-tap goal completes", case_simple_tap),
    "locked": ("locked device hands over with its own status", case_locked_device),
    "honest_failure": ("unfinishable goal fails honestly, changes nothing", case_honest_failure),
}


def main() -> int:
    p = argparse.ArgumentParser(description=__doc__,
                                formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--serial", default=None, help="adb serial; default is the only device")
    p.add_argument("--cases", default=",".join(CASES),
                   help="comma-separated case names, or 'all'")
    p.add_argument("--list", action="store_true", help="list the cases and exit")
    p.add_argument("--install", action="store_true",
                   help="install the freshly built debug APK first (installs clear the "
                        "accessibility binding, which this script re-applies)")
    args = p.parse_args()

    if args.list:
        for name, (desc, _) in CASES.items():
            print(f"  {name:16s} {desc}")
        return 0

    if args.serial:
        mcp.SERIAL = args.serial
    devices = [l.split()[0] for l in adb("devices").splitlines()[1:] if l.strip().endswith("device")]
    if not devices:
        print("No device attached. Reconnect the phone (or boot the emulator) first.", file=sys.stderr)
        return 2
    serial = args.serial or devices[0]
    print(f"device: {serial}  ({adb('shell', 'getprop', 'ro.product.model', serial=serial).strip()}, "
          f"Android {adb('shell', 'getprop', 'ro.build.version.release', serial=serial).strip()})")
    print(f"app:    {adb('shell', 'dumpsys', 'package', PKG, serial=serial).splitlines()[0].strip() if False else PKG}\n")

    if args.install:
        apk = os.path.join(REPO, "app", "build", "outputs", "apk", "debug", "app-debug.apk")
        if not os.path.exists(apk):
            print(f"no APK at {apk} — run: gradle :app:assembleDebug", file=sys.stderr)
            return 2
        print(f"installing {apk}")
        print("  " + adb("install", "-r", "-g", apk, serial=serial).strip().splitlines()[-1])

    mcp.ensure_forward()
    adb("shell", "settings", "put", "secure", "enabled_accessibility_services", SERVICE, serial=serial)
    adb("shell", "settings", "put", "secure", "accessibility_enabled", "1", serial=serial)
    adb("shell", "am", "start", "-n", f"{PKG}/com.example.MainActivity", serial=serial)
    time.sleep(5)

    print("preflight:")
    if not preflight(serial):
        print("\n(continuing anyway — cases that need the on-device planner will fail honestly)\n")
    else:
        print()

    names = list(CASES) if args.cases == "all" else [c.strip() for c in args.cases.split(",") if c.strip()]
    unknown = [n for n in names if n not in CASES]
    if unknown:
        print(f"unknown case(s): {', '.join(unknown)}", file=sys.stderr)
        return 2

    original_bt = bluetooth_on(serial)
    results = []
    for name in names:
        desc, fn = CASES[name]
        print(f"▶ {name}: {desc}")
        try:
            ok, detail = fn(serial)
        except Exception as e:  # a case that cannot run is a failure, not a skip
            ok, detail = False, f"exception: {type(e).__name__}: {e}"
        print(f"  {'PASS' if ok else 'FAIL'}  {detail}\n")
        results.append((name, ok, detail))

    if original_bt in ("0", "1"):
        set_bluetooth(serial, original_bt == "1")
        print(f"(bluetooth restored to {'on' if original_bt == '1' else 'off'})\n")

    passed = sum(1 for _, ok, _ in results if ok)
    print(f"=== {passed}/{len(results)} passed ===")
    for name, ok, _ in results:
        if not ok:
            print(f"  failed: {name}")
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
