#!/usr/bin/env bash
set -euo pipefail
exec > >(tee /tmp/manny-test-install-over.log) 2>&1
pkg=app.mannybrowser
adb root
adb wait-for-device
adb install --no-streaming /tmp/prior/Manny-0.4.37-test.apk
adb shell dumpsys package "$pkg" | grep 'versionCode=231 '
base=/data/user/0/$pkg
uid=$(adb shell stat -c %u "$base" | tr -d '\r')
marker=$base/files/manny-upgrade-proof
adb shell "mkdir -p $base/files && chown $uid:$uid $base/files && echo persisted > $marker && chown $uid:$uid $marker"
test "$(adb shell cat "$marker" | tr -d '\r')" = persisted
# Model the existing rolling session with neutral fixture data. Compare the actual
# settings bytes as well as an independent app-file marker and the UID.
settings=$base/shared_prefs/manny.xml
cat > /tmp/manny-neutral-session.xml <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="session">{"v":1,"current":1,"tabs":[{"url":null,"title":"Fixture one"},{"url":null,"title":"Fixture two"}],"groups":[{"name":"Neutral fixture","color":2,"members":[0,1]}]}</string></map>
XML
adb push /tmp/manny-neutral-session.xml /data/local/tmp/manny-neutral-session.xml
adb shell "mkdir -p $base/shared_prefs && cp /data/local/tmp/manny-neutral-session.xml $settings && chown $uid:$uid $base/shared_prefs $settings && chmod 700 $base/shared_prefs && chmod 600 $settings && restorecon -R $base/shared_prefs"
adb exec-out cat "$settings" | cmp /tmp/manny-neutral-session.xml -
adb install --no-streaming -r /tmp/manny-new.apk
new_code=$(adb shell dumpsys package "$pkg" | sed -n 's/^[[:space:]]*versionCode=\([0-9]*\) .*/\1/p' | tr -d '\r')
test "$new_code" -gt 231
test "$(adb shell cat "$marker" | tr -d '\r')" = persisted
test "$(adb shell stat -c %u "$base" | tr -d '\r')" = "$uid"
adb exec-out cat "$settings" | cmp /tmp/manny-neutral-session.xml -
echo 'INSTALL_OVER_OK: version advanced, fixture session bytes, data marker and package UID preserved'
