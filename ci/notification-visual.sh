#!/usr/bin/env bash
set -euo pipefail
mkdir -p evidence
pkg=app.mannybrowser
adb install -r artifacts/app/build/outputs/apk/debug/app-debug.apk
adb install -r artifacts/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS
adb shell cmd locale set-app-locales "$pkg" --user 0 --locales en
adb reverse tcp:8765 tcp:8765
python3 ci/fixture.py > evidence/fixture.log 2>&1 &
fixture=$!
trap 'kill "$fixture" || true' EXIT
bash ci/fixture-probe.sh evidence
adb shell am instrument -w -e diagExpectedLocale en -e diagLauncherHealth false \
  -e class 'app.mannybrowser.AdBlockSmokeTest#androidDownloadManagerAndStreamPostStartAndFinish' \
  app.mannybrowser.test/androidx.test.runner.AndroidJUnitRunner | tee evidence/instrumentation.txt
bash ci/smoke-result.sh 1 evidence/instrumentation.txt
adb shell cmd statusbar expand-notifications
sleep 2
adb exec-out screencap -p > evidence/manny-download-notification-shade.png
adb shell uiautomator dump /sdcard/manny-notification-shade.xml
adb pull /sdcard/manny-notification-shade.xml evidence/
