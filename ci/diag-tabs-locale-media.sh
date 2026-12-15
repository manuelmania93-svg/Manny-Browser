#!/usr/bin/env bash
set -euo pipefail
mkdir -p evidence
pkg=app.mannybrowser
app=artifacts/candidate/app/build/outputs/apk/debug/app-debug.apk
tests=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
sha256sum "$app" "$tests" | tee evidence/apks.sha256
adb install -r "$app"
adb install -r "$tests"
adb shell pm clear "$pkg"
adb shell cmd locale set-app-locales "$pkg" --user 0 --locales "$DIAG_LOCALE"
adb shell cmd locale get-app-locales "$pkg" --user 0 | tee evidence/locale-readback.txt
grep -Fq "[$DIAG_LOCALE]" evidence/locale-readback.txt
adb shell am force-stop "$pkg"
adb reverse tcp:8765 tcp:8765
python3 ci/fixture.py > evidence/fixture.log 2>&1 &
fixture=$!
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
trap 'kill "$fixture" "$logger" "$monitor" || true' EXIT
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
# App state and locale are fully prepared before the final focus probe.
if [[ "$DIAG_SUITE" == tabs ]]; then
    sleep 8
    bash ci/launcher-health.sh tabs evidence
    filter=app.mannybrowser.TabGroupsTest,app.mannybrowser.TabScreenTest
    expected=9
    launcher=true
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
grep -Fq "OK ($expected tests)" evidence/instrumentation.txt
