#!/usr/bin/env python3
"""Places the real widget on the emulator's Home screen and proves that it updates while the screen is
on, stops using the processor while it is off, and catches up as soon as it turns on again."""
import time
import re
from pathlib import Path
from neutral_screenshot import assert_region_color, platform_roles

import ui_tour as ui
from reliability import focus, live_widget_bounds

PKG = "dev.n2k02.chargewatt"


def labels():
    return [t for n in ui.nodes() if (t := n.get("text") or n.get("content-desc"))]


def fail(reason):
    print("  shows:", " | ".join(labels()))
    log = ui.adb("logcat", "-d", "-v", "brief", "-t", "3000", check=False).splitlines()
    print("\n".join(l[:240] for l in log if any(k in l.lower() for k in ("widget", "launcher", "chargewatt"))
                    and "AccessibilityNode" not in l)[-9000:])
    raise SystemExit(f"::error::Live widget test: {reason}")


def until(what, part, seconds):
    start = time.time()
    while time.time() - start < seconds:
        if any(part in t for t in labels()):
            print(f"OK: {what} ({time.time() - start:.0f} s)", flush=True)
            return
        time.sleep(1)
    fail(what + " did not happen")


def cpu_ms():
    pid = ui.adb("shell", "pidof", PKG).split()[0]
    fields = ui.adb("shell", "cat", f"/proc/{pid}/stat").rsplit(")", 1)[1].split()
    return (int(fields[11]) + int(fields[12])) * 10


def temperature(tenths):
    ui.adb("shell", "dumpsys", "battery", "set", "temp", str(tenths))


def used(seconds):
    before = cpu_ms()
    time.sleep(seconds)
    return cpu_ms() - before


temperature(310)
ui.adb("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
time.sleep(5)  # The warm battery notice from the page walk leaves first and moves the button.
confirm = None
for _ in range(3):
    button = ui.wait_for("Add widget")
    if button is None:
        fail("the app did not offer the widget")
    ui.tap(button)
    for label in ("Add to home screen", "Add to Home screen", "Add automatically"):
        if confirm is None:
            confirm = ui.wait_for(label, 3)
    if confirm is not None:
        break
if confirm is None:
    fail("the launcher did not ask to place the widget")
ui.tap(confirm)
time.sleep(4)
if any("Add widget" == t for t in labels()):
    fail("the card stayed after the widget was placed")
ui.adb("shell", "input", "keyevent", "KEYCODE_HOME")
time.sleep(2)
if "WidgetPollingService" not in ui.adb("shell", "dumpsys", "activity", "services", PKG):
    fail("the widget service is not running")
until("the widget shows the reading", "31", 15)
temperature(330)
until("the widget follows a change on Home", "33", 15)

def locate_live_widget(temperature, seconds=30):
    # The real widget was already pinned and updated; launcher theme recreation
    # can move Home to the first workspace page. Search a bounded number of
    # adjacent pages, require its registered provider and exact widget identity.
    registration=ui.adb("shell","dumpsys","appwidget")
    if PKG not in registration or "ChargeWattWidget" not in registration:
        fail("real widget provider is not registered with Android")
    width,height=map(int,re.findall(r"(\d+)x(\d+)",ui.adb("shell","wm","size"))[-1])
    deadline=time.monotonic()+seconds
    direction=[-1,-1,1,1,1,-1]
    attempt=0
    while time.monotonic()<deadline:
        visible=ui.nodes()
        launcher=focus() in ("com.google.android.apps.nexuslauncher","com.android.launcher3")
        if launcher:
            found=live_widget_bounds(visible,temperature,PKG)
            if found is not None:
                print(f"OK: actual pinned widget {temperature}° at {found}",flush=True)
                return found
        if launcher and attempt<len(direction):
            d=direction[attempt];attempt+=1
            x1=width*8//10 if d<0 else width*2//10
            x2=width*2//10 if d<0 else width*8//10
            ui.adb("shell","input","swipe",str(x1),str(height//2),str(x2),str(height//2),"350")
        time.sleep(1)
    fail("actual registered widget with fresh reading not visible on bounded launcher pages")


def system_widget_shot(mode):
    ui.adb("shell","cmd","uimode","night",mode)
    time.sleep(4)
    ui.adb("shell","input","keyevent","KEYCODE_HOME")
    bounds=locate_live_widget(33)
    path=Path("ui-tour")/f"system-widget-{mode}.png"
    path.parent.mkdir(exist_ok=True)
    path.write_bytes(ui.adb("exec-out","screencap","-p",binary=True))
    roles=platform_roles(PKG)
    assert_region_color(path,bounds,[roles["surface"]],minimum_fraction=.15)
    return roles["surface"]

try:
    light=system_widget_shot("no")
    dark=system_widget_shot("yes")
    assert light!=dark,"Default widget did not adapt to actual system light/dark roles"
finally:
    ui.adb("shell","cmd","uimode","night","no")
    time.sleep(3)


def gate_events(kind):
    log = ui.adb("logcat", "-d", "-s", "ChargeWattPolling:I", "*:S", check=False)
    if kind == "WAIT":
        return [int(x) for x in re.findall(r"BG_GATE_WAIT screen=true activity=true cycles=(\d+)", log)]
    return [int(x) for x in re.findall(r"BG_GATE_RESUMED cycles=(\d+)", log)]


def gate_event(kind, old, seconds=20):
    start = time.monotonic()
    while time.monotonic() - start < seconds:
        values = gate_events(kind)
        if len(values) > old:
            return values[-1]
        time.sleep(1)
    fail("widget sampling owner did not change: " + kind)


# Actual active widget service must suspend while the dashboard is resumed,
# then wake promptly on launcher Home without redundant periodic cycles.
waits = len(gate_events("WAIT"))
resumes = len(gate_events("RESUMED"))
ui.adb("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
blocked = gate_event("WAIT", waits)
time.sleep(12)
if len(gate_events("RESUMED")) != resumes:
    fail("background sampler reopened while the dashboard was visible")
ui.adb("shell", "input", "keyevent", "KEYCODE_HOME")
released = gate_event("RESUMED", resumes)
if released != blocked:
    fail(f"background periodic cycles during dashboard ownership: {blocked} -> {released}")
print("OK: 12-second dashboard ownership, zero background periodic cycles and prompt Home handoff", flush=True)
on = used(20)
ui.adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
time.sleep(12)
temperature(360)
time.sleep(3)
off = used(20)
print(f"OK: processor time in 20 s: {on} ms with the screen on, {off} ms with it off", flush=True)
if off > max(60, on // 4):
    fail("sampling did not pause with the screen off")
ui.adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
ui.adb("shell", "wm", "dismiss-keyguard")
locate_live_widget(36,seconds=20)
if f"Process: {PKG}" in ui.adb("logcat", "-d", "-b", "crash", check=False):
    fail("the app crashed")
ui.adb("shell", "dumpsys", "battery", "reset")
print("PASS: live widget test")
