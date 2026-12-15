#!/usr/bin/env bash
set -euo pipefail
evidence_dir="evidence/${SMOKE_HALVES:-combined}"
mkdir -p "$evidence_dir"
adb install -r "$(find artifacts -name app-debug.apk | head -1)"
adb install -r "$(find artifacts -name '*androidTest.apk' | head -1)"
python3 ci/fixture.py > "$evidence_dir/fixture.log" 2>&1 &
FIXTURE_PID=$!
trap 'kill "$FIXTURE_PID" 2>/dev/null || true' EXIT
adb reverse tcp:8765 tcp:8765
adb logcat -c
adb logcat > "$evidence_dir/logcat-live.txt" 2>&1 &
LOG_PID=$!
trap 'kill "$FIXTURE_PID" "$LOG_PID" 2>/dev/null || true' EXIT
run_instrumentation() { # run_instrumentation <language> <out-file> [class-filter]
  local language="$1" out="$2" filter="${3:-}"
  # Every adb call is bounded: a dead/offline emulator makes unbounded adb calls
  # block forever (run 46405484270 burned 28 min this way until the job timeout).
  if ! timeout 120 adb wait-for-device; then
    adb reconnect offline 2>/dev/null || true
    if ! timeout 120 adb wait-for-device; then
      echo "device never came back online" | tee -a "$out"
      return 0
    fi
  fi
  timeout 60 adb shell cmd locale set-app-locales app.mannybrowser --locales "$language" || true
  # Fresh app state per invocation: leftover bookmarks/tabs from a previous
  # locale or a failed full run make retried methods fail deterministically.
  timeout 60 adb shell pm clear app.mannybrowser || true
  timeout 30 adb shell am force-stop app.mannybrowser || true
  # 15 min bound per invocation: the full suite takes ~7 min; a killed run has
  # no result marker, so run_until_complete treats it as an infra crash and
  # restarts fresh instead of hanging to the job timeout.
  if [ -n "$filter" ]; then
    timeout 900 adb shell am instrument -w -e class "$filter" app.mannybrowser.test/androidx.test.runner.AndroidJUnitRunner | tee "$out" || true
  else
    timeout 900 adb shell am instrument -w app.mannybrowser.test/androidx.test.runner.AndroidJUnitRunner | tee "$out" || true
  fi
  timeout 60 adb pull /sdcard/Android/data/app.mannybrowser/files/manny-evidence/. "$evidence_dir/" || true
}

# A completed instrumentation run always ends with a result marker. When adb or
# the emulator dies mid-run (exit 255, connection reset), the output has dots
# but no marker - that is an infrastructure crash, not a test failure.
run_completed() { grep -qE 'OK \(|FAILURES|INSTRUMENTATION_FAILED|Process crashed' "$1"; }

# run_until_complete <language> <out-file> [class-filter]
# Re-runs the whole invocation fresh (pm clear inside run_instrumentation) up to
# two times when instrumentation died without a result. Real test failures are
# returned to the caller for the per-method retry logic below.
run_until_complete() {
  local language="$1" out="$2" filter="${3:-}" crash=0
  while true; do
    run_instrumentation "$language" "$out" "$filter"
    if run_completed "$out"; then return 0; fi
    crash=$((crash + 1))
    if [ "$crash" -gt 2 ]; then
      echo "instrumentation died without a result 3 times, giving up" | tee -a "$out"
      return 1
    fi
    echo "instrumentation died without a result (adb/emulator crash), fresh restart $crash/2" | tee -a "$out"
  done
}

result_ok() { grep -q 'OK (' "$1" && ! grep -q 'FAILURES\|INSTRUMENTATION_FAILED\|Process crashed' "$1"; }

# One full-suite invocation rides the dalvik ceiling by the end of the run: the app
# process accumulates across suites (adblock list reloads per launch, video fixtures)
# and OOMs past the ~576 MiB cap in the LAST suite (run 49555950280, both locales).
# Splitting into two filtered invocations per locale resets the process (pm clear)
# between halves, so each half gets its own fresh heap.
run_suite() { # run_suite <language> <half> <class-filter>
  local language="$1" half="$2" filter="$3"
  local out="$evidence_dir/instrumentation-$language-$half.txt"
  run_until_complete "$language" "$out" "$filter" || return 1
  if result_ok "$out"; then return 0; fi
  return 2
}

status=0
for language in ${SMOKE_LOCALES:-en de}; do
for half in ${SMOKE_HALVES:-media tabs launcher}; do
  case "$half" in
    media) filter="app.mannybrowser.AdBlockSmokeTest,app.mannybrowser.BrowserSmokeTest" ;;
    tabs)  filter="app.mannybrowser.TabGroupsTest,app.mannybrowser.TabScreenTest" ;;
    launcher) filter="app.mannybrowser.LauncherIconTest" ;;
    *) exit 2 ;;
  esac
  out="$evidence_dir/instrumentation-$language-$half.txt"
  # Tabs and launcher each get one clean, separately gated invocation.
  # No retry can hide a drag failure or an unhealthy launcher.
  if [[ "$half" == tabs || "$half" == launcher ]]; then
    if ! bash ci/launcher-health.sh "$half" "$evidence_dir"; then status=1; continue; fi
    run_instrumentation "$language" "$out" "$filter"
    expected=9
    if [[ "$half" == launcher ]]; then expected=1; fi
    if ! result_ok "$out" || ! grep -Fq "OK ($expected tests)" "$out"; then status=1; fi
    continue
  fi
  rc=0
  run_suite "$language" "$half" "$filter" || rc=$?
  if [ "$rc" = 1 ]; then status=1; continue; fi
  if [ "$rc" = 2 ]; then
    # Emulator input races flake individual methods at DIFFERENT steps run to
    # run (TabGroupsTest failed at a different assertion on the retry than on
    # the first pass). Re-run only the failed methods, in a fresh process with
    # cleared app data, up to two attempts; only a method failing every
    # attempt fails the job.
    previous="$out"
    for attempt in 1 2; do
      retry=$( { sed -nE 's/^[0-9]+\) ([A-Za-z0-9_]+)\(([A-Za-z0-9_.]+)\)$/\2#\1/p' "$previous"; \
                 sed -nE 's/^Error in ([A-Za-z0-9_]+)\(([A-Za-z0-9_.]+)\):$/\2#\1/p' "$previous"; } | sort -u | paste -sd, -)
      echo "retry attempt $attempt for failed methods: $retry" | tee -a "$out"
      if [ -z "$retry" ]; then status=1; break; fi
      previous="$evidence_dir/instrumentation-$language-$half-retry$attempt.txt"
      run_until_complete "$language" "$previous" "$retry" || status=1
      if result_ok "$previous"; then break; fi
      if [ "$attempt" = 2 ]; then status=1; fi
    done
  fi
done
done
# Bounded like every other adb call above: an offline emulator here once
# burned the whole job to its timeout (run 48722389595).
timeout 120 adb logcat -d > "$evidence_dir/logcat.txt" || true

exit "$status"
