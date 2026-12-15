#!/usr/bin/env bash
set -euo pipefail
mode=$1
out=$2
mkdir -p "$out"
log="$out/launcher-health.log"
launcher=com.google.android.apps.nexuslauncher
handled=false
case "$mode" in tabs|launcher) ;; *) exit 2 ;; esac
probe_focus() {
    timeout 6 adb shell dumpsys window displays > "$out/launcher-windows.txt" || return 1
    grep -m1 'mCurrentFocus=Window{' "$out/launcher-windows.txt"
}
for attempt in {1..20}; do
    focus=$(probe_focus || true)
    printf '%02d %s\n' "$attempt" "$focus" | tee -a "$log"
    if [[ "$focus" == *'Application Not Responding:'* ]]; then
        timeout 5 adb exec-out screencap -p > "$out/launcher-anr.png" || true
        if [[ "$mode" != tabs || "$focus" != *"Application Not Responding: $launcher}"* || "$handled" == true ]]; then
            echo 'Android ANR dialog is blocking the test environment; no assertion was run.' | tee -a "$log"
            exit 1
        fi
        # The exact launcher ANR owns focus. Validate it again in the hierarchy,
        # then tap only its Android Close app action. Never dismiss a Manny ANR.
        path=/sdcard/manny-ci-launcher-anr.xml
        timeout 12 adb shell uiautomator dump "$path"
        timeout 6 adb pull "$path" "$out/launcher-anr.xml"
        coordinates=$(python3 ci/launcher-anr-action.py "$out/launcher-anr.xml")
        read -r x y <<< "$coordinates"
        [[ "$(probe_focus || true)" == "$focus" ]]
        timeout 6 adb shell input tap "$x" "$y"
        handled=true
        sleep 3
        timeout 6 adb shell input keyevent KEYCODE_HOME
    elif [[ "$focus" == *" $launcher/.NexusLauncherActivity}" ||
            "$focus" == *" $launcher/$launcher.NexusLauncherActivity}" ]]; then
        # Require the same healthy window across two polls, including launcher-only tests.
        sleep 2
        stable=$(probe_focus || true)
        if [[ "$stable" == "$focus" ]]; then
            printf 'Launcher holds focus normally; dismissed prior launcher ANR: %s\n' "$handled" | tee -a "$log"
            exit 0
        fi
    fi
    sleep 2
done
echo 'Launcher did not reach healthy foreground focus before instrumentation.' | tee -a "$log"
exit 1
