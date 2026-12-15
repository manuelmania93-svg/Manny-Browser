#!/usr/bin/env bash
set -euo pipefail
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cat > "$work/adb" <<'MOCK'
#!/usr/bin/env bash
if [[ "$*" == 'shell dumpsys window displays' ]]; then
    printf '%s\n' "$MOCK_FOCUS"
elif [[ "$*" == 'exec-out screencap -p' ]]; then
    printf '%s\n' 'mock screenshot'
else
    printf 'Unexpected mocked adb action: %s\n' "$*" >&2
    exit 2
fi
MOCK
printf '#!/usr/bin/env bash\nexit 0\n' > "$work/sleep"
chmod +x "$work/adb" "$work/sleep"
export PATH="$work:$PATH"
for mode in tabs launcher; do
    MOCK_FOCUS='mCurrentFocus=Window{123 u0 com.google.android.apps.nexuslauncher/.NexusLauncherActivity}' bash ci/launcher-health.sh "$mode" "$work/short-$mode"
    MOCK_FOCUS='mCurrentFocus=Window{123 u0 com.google.android.apps.nexuslauncher/com.google.android.apps.nexuslauncher.NexusLauncherActivity}' bash ci/launcher-health.sh "$mode" "$work/full-$mode"
done
if MOCK_FOCUS='mCurrentFocus=Window{123 u0 Application Not Responding: app.mannybrowser}' bash ci/launcher-health.sh tabs "$work/manny-anr"; then exit 1; fi
if MOCK_FOCUS='mCurrentFocus=Window{123 u0 Application Not Responding: com.google.android.apps.nexuslauncher}' bash ci/launcher-health.sh launcher "$work/launcher-anr"; then exit 1; fi
for captured in "$@"; do
    MOCK_FOCUS=$(grep 'mCurrentFocus=Window{' "$captured" | tail -1 | cut -c4-) bash ci/launcher-health.sh tabs "$work/$(basename "$(dirname "$(dirname "$captured")")")-$(basename "$(dirname "$captured")")"
done
