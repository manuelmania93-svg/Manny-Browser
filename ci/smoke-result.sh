#!/usr/bin/env bash
set -euo pipefail
expected=$1
output=$2
unit=tests
if [[ "$expected" == 1 ]]; then unit=test; fi
complete=false
while IFS= read -r line || [[ -n "$line" ]]; do
    line=${line%$'\r'}
    case "$line" in
        *'FAILURES!!!'*|*INSTRUMENTATION_FAILED*|*'Process crashed'*) exit 1 ;;
        "OK ($expected $unit)") complete=true ;;
    esac
done < "$output"
[[ "$complete" == true ]]
