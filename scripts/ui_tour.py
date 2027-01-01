#!/usr/bin/env python3
"""Drives the installed release APK on an emulator and fails when a page is missing or the app dies.

Usage: ui_tour.py PACKAGE STEPS_FILE. One step per line:
  tap TEXT | try TEXT | expect TEXT | absent TEXT | type TEXT | back | shell COMMAND | launch | wait SECONDS | shot NAME
TEXT matches the start of a visible text or description. Screenshots go to ui-tour/.
"""
import pathlib
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from neutral_screenshot import assert_neutral_dark, assert_system_selected, platform_roles, two_system_palettes


def adb(*args, check=True, binary=False):
    done = subprocess.run(["adb", *args], capture_output=True, timeout=60)
    if check and done.returncode:
        raise SystemExit(f"::error::adb {' '.join(args)}: {done.stderr.decode(errors='replace')[:400]}")
    return done.stdout if binary else done.stdout.decode(errors="replace")


def nodes():
    for _ in range(4):
        adb("shell", "rm", "-f", "/sdcard/tour.xml", check=False)
        adb("shell", "uiautomator", "dump", "/sdcard/tour.xml", check=False)
        raw = adb("exec-out", "cat", "/sdcard/tour.xml", check=False)
        try:
            found = list(ET.fromstring(raw[raw.index("<?xml"):]).iter("node"))
            # A slow emulator can stall its own launcher. The app under test gets no such pass.
            stalled = ("Pixel Launcher isn't", "System UI isn't", "Process system isn't")
            if any(n.get("text", "").startswith(stalled) for n in found):
                tap(next(n for n in found if n.get("text") == "Wait"))
                continue
            return found
        except (ValueError, ET.ParseError):
            time.sleep(1)
    return []


def find(text):
    # The last match wins: menus and bottom bars come after page content.
    hits = [n for n in nodes() if any(n.get(k, "").startswith(text) for k in ("text", "content-desc"))]
    exact = [n for n in hits if text in (n.get("text"), n.get("content-desc"))]
    candidates = exact or hits
    clickable = [n for n in candidates if n.get("clickable") == "true" and n.get("enabled") == "true"]
    return (clickable or candidates or [None])[-1]


def wait_for(text, seconds=12):
    end = time.time() + seconds
    while True:
        node = find(text)
        if node is not None or time.time() > end:
            return node
        time.sleep(0.5)


def tap(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(1)


def tap_to(source, destination):
    # Retry only while the intended destination is absent and the same source is visible.
    for _ in range(3):
        if wait_for(destination, 1) is not None:
            return True
        control = wait_for(source, 5)
        if control is None:
            return False
        tap(control)
        if wait_for(destination, 5) is not None:
            return True
    return False


def back_to(source, destination):
    # Use the real system Back action. Don't accidentally leave the destination
    # on a slow emulator: only retry while the previous page is still visible.
    if wait_for(source, 5) is None:
        return False
    for _ in range(3):
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        if wait_for(destination, 8) is not None:
            return True
        if wait_for(source, 3) is None:
            return False
    return False


def scroll():
    width, height = map(int, re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))[-1])
    x = str(width // 2)
    adb("shell", "input", "swipe", x, str(height * 2 // 3), x, str(height * 3 // 8), "300")
    time.sleep(1)


def main():
    package, steps = sys.argv[1], pathlib.Path(sys.argv[2]).read_text().splitlines()
    out = pathlib.Path("ui-tour")
    out.mkdir(exist_ok=True)
    adb("logcat", "-c", check=False)

    def shot(name):
        (out / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))

    def fail(reason):
        shot("failure")
        seen = [n.get("text") or n.get("content-desc") for n in nodes()]
        (out / "crash.txt").write_text(adb("logcat", "-d", "-b", "crash", check=False))
        raise SystemExit(f"::error::UI tour: {reason}. On screen: {[s for s in seen if s][:40]}")

    for line in (s.strip() for s in steps):
        if not line or line.startswith("#"):
            continue
        action, _, value = line.partition(" ")
        print(line, flush=True)
        if action in ("tap", "expect"):
            node = wait_for(value, 5)
            for _ in range(5):
                if node is not None:
                    break
                # It may be further down the page.
                scroll()
                node = find(value)
            if node is None:
                fail(f"'{value}' not found")
            if action == "tap":
                tap(node)
        elif action == "tap_to":
            source, destination = value.split("|", 1)
            if not tap_to(source, destination):
                fail(f"'{destination}' not shown after tapping '{source}'")
        elif action == "try":
            node = wait_for(value, 3)
            if node is not None:
                tap(node)
        elif action == "absent":
            if find(value) is not None:
                fail(f"'{value}' should not be shown")
        elif action == "type":
            adb("shell", "input", "text", value.replace(" ", "%s"))
            time.sleep(1)
        elif action == "back_to":
            source, destination = value.split("|", 1)
            if not back_to(source, destination):
                fail(f"Back did not return from '{source}' to '{destination}'")
        elif action == "back":
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(1)
        elif action == "launch":
            adb("shell", "am", "start", "-W", "-n", f"{package}/.MainActivity")
            time.sleep(4)
        elif action == "shell":
            adb("shell", value, check=False)
        elif action == "wait":
            time.sleep(float(value))
        elif action == "shot":
            shot(value)
            if "dark-neutral" in value or "dark-large" in value:
                assert_neutral_dark(out / f"{value}.png", require_group="updates" not in value,
                    platform=platform_roles(package), require_selected=("home" in value or "settings" in value))
            if value in ("1-home-charging","3-settings"):
                assert_system_selected(out / f"{value}.png",platform_roles(package))
            if value=="1-home-charging":
                def palette_capture(index):
                    adb("shell","am","start","-W","-n",f"{package}/.MainActivity")
                    assert wait_for("AC charging",15) is not None
                    name=f"1-system-palette-{index}"
                    shot(name)
                    return out/(name+".png")
                two_system_palettes(package,palette_capture)
                adb("shell","am","start","-W","-n",f"{package}/.MainActivity")
                assert wait_for("AC charging",15) is not None
            print("  shows:", " | ".join(t for n in nodes() if (t := n.get("text") or n.get("content-desc"))), flush=True)
        else:
            raise SystemExit(f"Unknown step: {line}")
        if action != "shell" and not adb("shell", "pidof", package, check=False).strip():
            fail(f"the app is not running after '{line}'")
    crashes = adb("logcat", "-d", "-b", "crash", check=False)
    if f"Process: {package}" in crashes:
        fail("the app crashed")
    print(f"PASS: {package} UI tour")


if __name__ == "__main__":
    main()
