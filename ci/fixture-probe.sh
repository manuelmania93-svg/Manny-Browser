#!/usr/bin/env bash
set -euo pipefail
out=$1
mkdir -p "$out"
# Host curl -> ADB forward -> guest 127.0.0.1:8765 -> ADB reverse -> host fixture.
# Curl owns the complete HTTP exchange rather than Android toybox nc's stdin EOF behavior.
port=$(timeout 10 adb forward tcp:0 tcp:8765 | tr -d '\r')
if [[ ! "$port" =~ ^[0-9]+$ ]]; then echo 'No ADB forward port allocated' >&2; exit 1; fi
trap 'timeout 10 adb forward --remove "tcp:$port" || true' EXIT
for attempt in {1..8}; do
    stem="$out/fixture-attempt-$attempt"
    rc=0
    curl --noproxy '*' --silent --show-error --max-time 5 --connect-timeout 3 \
        --output "$stem.body" --write-out '%{http_code}\n' \
        "http://127.0.0.1:$port/" > "$stem.status" 2> "$stem.stderr" || rc=$?
    printf 'Round trip %s: curl=%s status=%s\n' "$attempt" "$rc" "$(cat "$stem.status")" | tee -a "$out/fixture-probe.log"
    if [[ "$rc" == 0 && "$(cat "$stem.status")" == 200 ]] &&
       grep -Fq '<title>Manny fixture</title>' "$stem.body"; then
        cp "$stem.body" "$out/guest-http.txt"
        echo 'Fixture verified by ADB round trip: true' | tee "$out/fixture-health.txt"
        exit 0
    fi
    sleep 2
done
echo 'Fixture verified by ADB round trip: false' | tee "$out/fixture-health.txt"
exit 1
