#!/usr/bin/env bash
set -euo pipefail
python3 scripts/test_reliability.py
python3 scripts/test_system_palette.py
PKG=dev.n2k02.chargewatt
adb install -r "$APK_NAME.apk"
# Preserve the previous manual-only host permission set after the shared updater repin.
permission_dump=$(adb shell dumpsys package "$PKG")
! grep -q 'android.permission.POST_NOTIFICATIONS' <<< "$permission_dump"
! grep -q 'moe.shizuku.manager.permission.API_V23' <<< "$permission_dump"
for attempt in 1 2; do
  echo "chargeWatt release startup attempt $attempt"
  adb shell am force-stop "$PKG" || true
  adb logcat -c
  # am start can exit successfully even when AndroidX Startup then crashes.
  adb shell am start -W -n "$PKG/.MainActivity"
  sleep 8
  adb logcat -d -v time > startup-logcat.txt
  grep -F "Native refresh policy active" startup-logcat.txt || { echo "Real dashboard did not use native refresh policy"; exit 1; }
  if grep -A20 "FATAL EXCEPTION" startup-logcat.txt | grep -F "Process: $PKG"; then
    echo "::error::Release APK crashed on startup"
    grep -A35 "FATAL EXCEPTION" startup-logcat.txt | tail -80 || true
    exit 1
  fi
  if ! adb shell pidof "$PKG" >/dev/null; then
    echo "::error::chargeWatt process died on launch"
    grep -E 'AndroidRuntime|FATAL EXCEPTION|WorkDatabase_Impl|ChargeWattStartup|dev.n2k02.chargewatt' startup-logcat.txt | tail -100 || true
    exit 1
  fi
done
python3 scripts/ui_tour.py "$PKG" scripts/ui_tour.txt
python3 scripts/reliability.py baseline "$PKG" ui-tour --component "$PKG/.MainActivity"
python3 scripts/reliability.py ui "$PKG" ui-tour --label Quit
PYTHONPATH=scripts python3 scripts/live_widget.py
adb shell am start -W -n "$PKG/.MainActivity"
sleep 4
python3 scripts/reliability.py quit "$PKG" ui-tour --service WidgetPollingService
echo "PASS: Release-signed APK launched twice and remained alive (API 35)"
