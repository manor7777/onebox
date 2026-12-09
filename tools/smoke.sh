#!/usr/bin/env bash
# Usage: smoke.sh <apk> <out-dir>. Installs and launches Onebox, visits the screens that work without an account
# (welcome, Add account, the drawer, Settings), and saves a screenshot of each, logcat and any crash trace.
set -u
apk="$1"; out="$2"; mkdir -p "$out"
adb install -r -g "$apk"
adb logcat -c

shot() { sleep 3; adb exec-out screencap -p > "$out/$1.png" || true; }

# Tap the centre of the first node whose text or content-desc matches $1.
tap() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  local b
  b=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -E "(text|content-desc)=\"$1\"" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]*' | tr '\n' ' ')
  if [ -z "$b" ]; then echo "not found: $1"; return 1; fi
  set -- $b
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
}

adb shell am start -W -n app.onebox/.MainActivity
shot 1-welcome
tap "Add an account" && shot 2-add-account
adb shell input keyevent KEYCODE_BACK; sleep 2
tap "Folders" && shot 3-drawer
tap "Settings" && shot 4-settings
adb shell input keyevent KEYCODE_BACK; sleep 2
# A fresh launch also shows the in-app crash screen if anything above crashed.
adb shell am start -W -n app.onebox/.MainActivity
shot 5-relaunch

# The same first screens in dark mode.
adb shell cmd uimode night yes; sleep 2
adb shell am force-stop app.onebox
adb shell am start -W -n app.onebox/.MainActivity
shot 6-dark-welcome
tap "Folders" && shot 7-dark-drawer
adb shell input keyevent KEYCODE_BACK; sleep 1
tap "Add an account" && shot 8-dark-add-account

adb logcat -d > "$out/logcat.txt" || true
awk '/FATAL EXCEPTION/{p=1} p&&/AndroidRuntime/{print} /^$/{p=0}' "$out/logcat.txt" > "$out/crash.txt" || true
echo "pid: $(adb shell pidof app.onebox)"
