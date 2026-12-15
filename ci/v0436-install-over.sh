#!/usr/bin/env bash
set -euo pipefail
exec > >(tee /tmp/manny-v0436-install.log) 2>&1
pkg=app.mannybrowser
adb root
adb wait-for-device
adb install --no-streaming /tmp/prior/Manny-0.4.35-test.apk
adb shell dumpsys package "$pkg" | grep 'versionCode=218 '
base=/data/user/0/$pkg
uid=$(adb shell stat -c %u "$base" | tr -d '\r')
marker=$base/files/manny-upgrade-proof
adb shell "mkdir -p $base/files && chown $uid:$uid $base/files && echo persisted > $marker && chown $uid:$uid $marker"
test "$(adb shell cat "$marker" | tr -d '\r')" = persisted
adb install --no-streaming -r /tmp/manny-new.apk
adb shell dumpsys package "$pkg" | grep 'versionCode=230 '
test "$(adb shell cat "$marker" | tr -d '\r')" = persisted
test "$(adb shell stat -c %u "$base" | tr -d '\r')" = "$uid"
echo 'INSTALL_OVER_OK: version advanced, data marker and package UID preserved'
