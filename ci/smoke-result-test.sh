#!/usr/bin/env bash
set -euo pipefail
output=$(mktemp)
trap 'rm -f "$output"' EXIT
printf '\nOK (1 test)\r\n\n' > "$output"
bash ci/smoke-result.sh 1 "$output"
if bash ci/smoke-result.sh 9 "$output"; then exit 1; fi
printf 'OK (9 tests)\n' > "$output"
bash ci/smoke-result.sh 9 "$output"
printf 'FAILURES!!!\nOK (9 tests)\n' > "$output"
if bash ci/smoke-result.sh 9 "$output"; then exit 1; fi
printf 'INSTRUMENTATION_FAILED\n' > "$output"
if bash ci/smoke-result.sh 9 "$output"; then exit 1; fi
