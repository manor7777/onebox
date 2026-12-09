#!/usr/bin/env bash
# Usage: smoke.sh <apk> <out-dir>. Installs, launches, waits, then saves logcat, any crash trace and a screenshot.
set -u
apk="$1"; out="$2"; mkdir -p "$out"
adb install -r -g "$apk"
adb logcat -c
adb shell am start -W -n app.onebox/.MainActivity
sleep 15
# Launch twice: the second launch also exercises the in-app crash screen if the first crashed.
adb shell am start -W -n app.onebox/.MainActivity
sleep 8
adb exec-out screencap -p > "$out/screen.png" || true
adb logcat -d > "$out/logcat.txt" || true
# The FATAL EXCEPTION block for our process.
awk '/FATAL EXCEPTION/{p=1} p&&/AndroidRuntime/{print} /^$/{p=0}' "$out/logcat.txt" > "$out/crash.txt" || true
adb shell pidof app.onebox > "$out/pid.txt" || true
echo "pid: $(cat "$out/pid.txt")"
