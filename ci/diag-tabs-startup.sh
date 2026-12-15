#!/usr/bin/env bash
set -euo pipefail
pkg=app.mannybrowser
mkdir -p evidence
adb logcat -c
adb logcat > evidence/logcat.txt 2>&1 &
logger=$!
trap 'kill "$logger" || true' EXIT
for variant in baseline candidate; do
    apks="artifacts/$variant/app/build/outputs/apk"
    dir="evidence/$variant"
    mkdir -p "$dir"
    sha256sum "$apks/debug/app-debug.apk" "$apks/androidTest/debug/app-debug-androidTest.apk" > "$dir/apks.sha256"
    adb install -r "$apks/debug/app-debug.apk" | tee "$dir/install-app.txt"
    adb install -r "$apks/androidTest/debug/app-debug-androidTest.apk" | tee "$dir/install-tests.txt"
    adb shell dumpsys package "$pkg" > "$dir/package.txt"
    adb shell pm clear "$pkg"
    adb shell cmd locale set-app-locales "$pkg" --locales en
    adb shell input keyevent KEYCODE_WAKEUP
    adb shell wm dismiss-keyguard
    adb shell input keyevent KEYCODE_HOME
    adb shell am force-stop "$pkg"
    # Fresh standalone launch, equivalent MAIN/LAUNCHER intent and task flags to the
    # test's launch() check. No instrumentation connection competes with UI dumps.
    SECONDS=0
    timeout 15 adb shell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10008000 -n "$pkg/.MainActivity" > "$dir/start.txt"
    if (( SECONDS < 20 )); then sleep "$((20 - SECONDS))"; fi
    date -u +%FT%TZ > "$dir/snapshot-time.txt"
    printf 'seconds since launch request: %s\n' "$SECONDS" >> "$dir/snapshot-time.txt"
    timeout 7 adb exec-out screencap -p > "$dir/startup.png" || true
    timeout 7 adb shell dumpsys activity activities > "$dir/activities.txt" || true
    timeout 7 adb shell dumpsys window windows > "$dir/windows.txt" || true
    device_xml="/sdcard/manny-startup-$variant.xml"
    if timeout 12 adb shell uiautomator dump "$device_xml" > "$dir/ui-dump.txt" 2>&1; then
        timeout 7 adb pull "$device_xml" "$dir/startup.xml" || true
    fi
    if [[ -s "$dir/startup.xml" ]]; then
        if grep -Fq 'content-desc="Tabs"' "$dir/startup.xml"; then
            printf '%s\n' 'Tabs accessibility label present at standalone startup' | tee "$dir/result.txt"
        else
            printf '%s\n' 'Tabs accessibility label not found in standalone startup hierarchy' | tee "$dir/result.txt"
        fi
    else
        printf '%s\n' 'Startup hierarchy unavailable' | tee "$dir/result.txt"
    fi
    adb shell am force-stop "$pkg"
done
test -s evidence/baseline/startup.png && test -s evidence/candidate/startup.png
test -s evidence/baseline/startup.xml && test -s evidence/candidate/startup.xml
