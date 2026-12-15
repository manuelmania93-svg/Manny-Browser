#!/usr/bin/env bash
set -euo pipefail
mkdir -p evidence
app=artifacts/candidate/app/build/outputs/apk/debug/app-debug.apk
tests=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
sha256sum "$app" "$tests" | tee evidence/apks.sha256
adb install -r "$app"
adb install -r "$tests"
adb shell pm clear app.mannybrowser
adb shell cmd locale set-app-locales app.mannybrowser --locales en
adb reverse tcp:8765 tcp:8765
python3 ci/fixture.py > evidence/fixture.log 2>&1 &
fixture=$!
adb logcat > evidence/logcat.txt 2>&1 &
logger=$!
trap 'kill "$fixture" "$logger" || true' EXIT
ready=false
for i in {1..12}; do
    kill -0 "$fixture"
    if timeout 5 adb shell "printf 'GET / HTTP/1.0\r\nHost: localhost\r\n\r\n' | toybox nc -w 2 127.0.0.1 8765" > evidence/guest-http.txt &&
       grep -Eq '^HTTP/1\.[01] 200 ' evidence/guest-http.txt &&
       grep -Fq '<title>Manny fixture</title>' evidence/guest-http.txt; then
        ready=true
        break
    fi
    sleep 1
done
printf 'Fixture verified from emulator: %s\n' "$ready" | tee evidence/fixture-health.txt
[ "$ready" = true ]
# One existing fixture case followed by one existing startup check; no media, drag or retry.
filter=app.mannybrowser.TabGroupsTest#oneSiteCardOpensMembersSwitchesClosesAndBackReturns,app.mannybrowser.TabScreenTest#headerSearchAndLayoutToggle
rc=0
timeout 420 adb shell am instrument -w -e class "$filter" app.mannybrowser.test/androidx.test.runner.AndroidJUnitRunner | tee evidence/instrumentation-en-startup.txt || rc=$?
timeout 60 adb pull /sdcard/Android/data/app.mannybrowser/files/manny-evidence/. evidence/ || true
test "$rc" -eq 0
grep -Fq 'OK (2 tests)' evidence/instrumentation-en-startup.txt
