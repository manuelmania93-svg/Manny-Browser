#!/usr/bin/env bash
set -euo pipefail
mkdir -p evidence
if [[ "$DIAG_LOCALE" == de ]]; then
    # ADB root and property changes are confined to the disposable Google APIs AVD.
    # Reboot so the Android framework starts with a German default, not just an app override.
    timeout 15 adb root | tee evidence/adb-root.txt
    timeout 30 adb wait-for-device
    timeout 10 adb shell setprop persist.sys.locale de-DE
    timeout 15 adb reboot
    timeout 80 adb wait-for-device
    booted=false
    for i in {1..35}; do
        if [[ "$(timeout 4 adb shell getprop sys.boot_completed | tr -d '\r' || true)" == 1 ]]; then booted=true; break; fi
        sleep 2
    done
    [ "$booted" = true ]
    timeout 10 adb shell input keyevent KEYCODE_WAKEUP
    timeout 10 adb shell wm dismiss-keyguard
    timeout 10 adb shell getprop persist.sys.locale | tee evidence/android-locale.txt
    grep -Eq '^de-DE[[:space:]]*$' evidence/android-locale.txt
    timeout 10 adb shell am get-config | tee evidence/android-config.txt
    grep -Eiq '(^|[- ,])de(-rDE|[- ,]|$)|b\+de\+DE' evidence/android-config.txt
fi
pkg=app.mannybrowser
app=${MANNY_SMOKE_APP:-artifacts/app/build/outputs/apk/debug/app-debug.apk}
tests=${MANNY_SMOKE_TESTS:-artifacts/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk}
sha256sum "$app" "$tests" | tee evidence/apks.sha256
adb install -r "$app"
adb install -r "$tests"
adb shell pm clear "$pkg"
adb shell cmd locale set-app-locales "$pkg" --user 0 --locales "$DIAG_LOCALE"
adb shell cmd locale get-app-locales "$pkg" --user 0 | tee evidence/locale-readback.txt
grep -Fq "[$DIAG_LOCALE]" evidence/locale-readback.txt
adb shell am force-stop "$pkg"
fixture=""
if [[ "$DIAG_SUITE" != launcher ]]; then
    adb reverse tcp:8765 tcp:8765
    python3 ci/fixture.py > evidence/fixture.log 2>&1 &
    fixture=$!
fi
adb logcat > evidence/logcat.txt 2>&1 &
logger=$!
(
    while true; do
        date -u +%FT%TZ
        free -m
        for f in /proc/pressure/{cpu,memory,io} /sys/fs/cgroup/memory.events; do
            if [[ -r "$f" ]]; then echo "$f"; cat "$f"; fi
        done
        ps -eo pid,rss,stat,comm | grep -E 'qemu-system|emulator' || true
        sleep 5
    done
) > evidence/host-pressure.log 2>&1 &
monitor=$!
trap 'if [[ -n "$fixture" ]]; then kill "$fixture" || true; fi; kill "$logger" "$monitor" || true' EXIT
if [[ "$DIAG_SUITE" == launcher ]]; then
    echo 'Fixture not required by launcher test' | tee evidence/fixture-health.txt
else
    ready=false
    for i in {1..12}; do
        kill -0 "$fixture"
        if timeout 5 adb shell "printf 'GET / HTTP/1.0\r\nHost: localhost\r\n\r\n' | toybox nc -w 2 127.0.0.1 8765" > evidence/guest-http.txt &&
           grep -Eq '^HTTP/1\.[01] 200 ' evidence/guest-http.txt &&
           grep -Fq '<title>Manny fixture</title>' evidence/guest-http.txt; then ready=true; break; fi
        sleep 1
    done
    printf 'Fixture verified from emulator: %s\n' "$ready" | tee evidence/fixture-health.txt
    [ "$ready" = true ]
fi
# App state and locale are fully prepared before the final focus probe.
if [[ "$DIAG_SUITE" == tabs ]]; then
    sleep 8
    bash ci/launcher-health.sh tabs evidence
    filter=app.mannybrowser.TabGroupsTest,app.mannybrowser.TabScreenTest
    expected=9
    launcher=true
elif [[ "$DIAG_SUITE" == launcher ]]; then
    sleep 8
    bash ci/launcher-health.sh launcher evidence
    filter=app.mannybrowser.LauncherIconTest
    expected=1
    launcher=false
elif [[ "$DIAG_SUITE" == adblock ]]; then
    filter=app.mannybrowser.AdBlockSmokeTest
    expected=11
    launcher=false
elif [[ "$DIAG_SUITE" == browser ]]; then
    filter=app.mannybrowser.BrowserSmokeTest
    expected=9
    launcher=false
else
    exit 2
fi
rc=0
timeout 900 adb shell am instrument -w -e diagExpectedLocale "$DIAG_LOCALE" -e diagLauncherHealth "$launcher" -e class "$filter" app.mannybrowser.test/androidx.test.runner.AndroidJUnitRunner | tee evidence/instrumentation.txt || rc=$?
printf '%s\n' "$rc" > evidence/instrumentation-exit.txt
timeout 35 adb pull /sdcard/Android/data/app.mannybrowser/files/manny-evidence/. evidence/ || true
test "$rc" -eq 0
bash ci/smoke-result.sh "$expected" evidence/instrumentation.txt
