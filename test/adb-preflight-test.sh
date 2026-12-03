#!/usr/bin/env bash
#
# Checks the adb device preflight without a device.
#
#   bash test/adb-preflight-test.sh
#
# .github/workflows/e2e-arm64.yml, .github/scripts/emulator-ui.sh and
# test/android-e2e.sh source test/adb-preflight.sh, which parses `adb devices`
# and refuses anything other than exactly one authorised device. A second
# transport to the same phone used to pass the old check and then fail in a
# later step as "more than one device/emulator". This test pins the parser and
# the zero/one/several paths with a stub adb, and checks that the e2e entry
# points still use the shared preflight.
#
# No adb, emulator or device is used.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
helper=$root/test/adb-preflight.sh
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

failures=0
pass() { printf '  ok    %s\n' "$1"; }
fail() {
    printf '  FAIL  %s\n' "$1"
    failures=$((failures + 1))
}

if [ ! -f "$helper" ]; then
    printf 'missing %s\n' "$helper" >&2
    exit 1
fi
# shellcheck source=test/adb-preflight.sh
. "$helper"

check_serials() {
    local label=$1 expected=$2 input=$3 actual
    actual=$(printf '%s' "$input" | adb_parse_device_serials)
    if [ "$actual" = "$expected" ]; then
        pass "$label"
    else
        fail "$label: expected [$expected], got [$actual]"
    fi
}

echo "the parser selects only authorised transports"
fixture_one=$'List of devices attached\nXPLO2EEA0001541\tdevice product:XPLORE2_EEA model:XPLORE_2 device:XPLORE2 transport_id:1\n'
check_serials "one device is selected" \
    "XPLO2EEA0001541" "$fixture_one"

fixture_two=$'List of devices attached\n127.0.0.1:5555\tdevice product:XPLORE2_EEA model:XPLORE_2 device:XPLORE2 transport_id:2\nemulator-5554\tdevice product:XPLORE2_EEA model:XPLORE_2 device:XPLORE2 transport_id:1\n'
check_serials "two transports are both listed" \
    $'127.0.0.1:5555\nemulator-5554' "$fixture_two"

fixture_states=$'List of devices attached\nold-1\toffline\nunauth-1\tunauthorized\ngood-1\tdevice\nrecovery-1\trecovery\n'
check_serials "offline, unauthorised and recovery transports are ignored" \
    "good-1" "$fixture_states"

fixture_crlf=$'List of devices attached\r\n  spaced-serial  \tdevice product:x transport_id:3\r\n'
check_serials "CRLF and extra whitespace are normalised" \
    "spaced-serial" "$fixture_crlf"

fixture_chatter=$'* daemon not running; starting now at tcp:5037\n* daemon started successfully\nList of devices attached\n\n'
check_serials "the header, daemon chatter and blank lines are ignored" \
    "" "$fixture_chatter"

fixture_none=$'List of devices attached\n'
check_serials "an empty device list yields no serial" \
    "" "$fixture_none"

# A stub that answers `adb devices` and records every call. Anything else is a
# bug in the preflight: it must not touch the device beyond the listing.
make_stub() {
    local dir=$1 fixture=$2
    mkdir -p "$dir"
    printf '%s' "$fixture" >"$dir/devices.txt"
    cat >"$dir/adb" <<'STUB'
#!/usr/bin/env bash
set -u
if [ -n "${ADB_CALL_LOG:-}" ]; then
    printf '%s\n' "$*" >>"$ADB_CALL_LOG"
fi
case "${1:-}" in
    devices)
        cat "$(dirname "$0")/devices.txt"
        exit "${ADB_DEVICES_STATUS:-0}"
        ;;
    *)
        printf 'unexpected adb call: %s\n' "$*" >&2
        exit 99
        ;;
esac
STUB
    chmod +x "$dir/adb"
}

# Runs adb_require_single_device in a child shell with the stub first on PATH.
# On success the child prints the serial it exported; on failure it stops with
# the helper's status and message. last_status and output are read by the tests.
run_require() {
    local stub=$1 envfile=$2 call_log=$3 adb_status=${4:-0} status
    : >"$envfile"
    : >"$call_log"
    set +e
    output=$(PATH="$stub:$PATH" GITHUB_ENV="$envfile" ADB_CALL_LOG="$call_log" \
        ADB_DEVICES_STATUS="$adb_status" bash -c '
            set -euo pipefail
            # shellcheck source=test/adb-preflight.sh
            . "$1"
            adb_require_single_device
            printf "ANDROID_SERIAL=%s\n" "$ANDROID_SERIAL"
        ' _ "$helper" 2>&1)
    status=$?
    set -e
    last_status=$status
}

run_has_device() {
    local stub=$1
    PATH="$stub:$PATH" bash -c '
        . "$1"
        if adb_has_device; then printf "yes\n"; else printf "no\n"; fi
    ' _ "$helper"
}

make_stub "$tmp/one" "$fixture_one"
make_stub "$tmp/two" "$fixture_two"
make_stub "$tmp/unauthorised" \
    $'List of devices attached\nunauth-1\tunauthorized\n'
make_stub "$tmp/none" "$fixture_none"
make_stub "$tmp/failing" $'error: cannot connect to daemon\n'

echo "adb_has_device sees an authorised transport"
if [ "$(run_has_device "$tmp/one")" = yes ]; then
    pass "one device is present"
else
    fail "one device was not detected"
fi
if [ "$(run_has_device "$tmp/two")" = yes ]; then
    pass "two transports are present (the guard refuses them later)"
else
    fail "two transports were not detected"
fi
if [ "$(run_has_device "$tmp/unauthorised")" = no ]; then
    pass "an unauthorised transport is not a device"
else
    fail "an unauthorised transport was counted as a device"
fi
if [ "$(run_has_device "$tmp/none")" = no ]; then
    pass "an empty list has no device"
else
    fail "an empty list was counted as a device"
fi

echo "one device is selected and pinned"
run_require "$tmp/one" "$tmp/env-one" "$tmp/calls-one"
if [ "$last_status" -eq 0 ]; then
    pass "one device succeeds"
else
    fail "one device exited $last_status: $output"
fi
if printf '%s\n' "$output" | grep -qxF 'using adb device XPLO2EEA0001541'; then
    pass "the selected serial is named"
else
    fail "the selected serial was not named: $output"
fi
if printf '%s\n' "$output" | grep -qxF 'ANDROID_SERIAL=XPLO2EEA0001541'; then
    pass "the selected serial is exported"
else
    fail "ANDROID_SERIAL was not exported: $output"
fi
if grep -qxF 'ANDROID_SERIAL=XPLO2EEA0001541' "$tmp/env-one"; then
    pass "GITHUB_ENV receives ANDROID_SERIAL"
else
    fail "GITHUB_ENV does not receive ANDROID_SERIAL: $(cat "$tmp/env-one")"
fi
if grep -qxF 'devices' "$tmp/calls-one"; then
    pass "the device list was read once"
else
    fail "adb devices was not called: $(cat "$tmp/calls-one")"
fi
if grep -qxF 'devices -l' "$tmp/calls-one"; then
    fail "a successful preflight printed the long device list"
else
    pass "a successful preflight needs no long device list"
fi

echo "two transports fail before the suite"
run_require "$tmp/two" "$tmp/env-two" "$tmp/calls-two"
if [ "$last_status" -ne 0 ]; then
    pass "two transports are refused"
else
    fail "two transports succeeded"
fi
if printf '%s\n' "$output" | grep -qF '::error::adb sees 2 devices; disconnect the stale transport'; then
    pass "the second transport is named as the cause"
else
    fail "the ambiguous-device error is missing: $output"
fi
for serial in 127.0.0.1:5555 emulator-5554; do
    if printf '%s\n' "$output" | grep -qF "$serial"; then
        pass "the device list shows $serial"
    else
        fail "the device list does not show $serial: $output"
    fi
done
if grep -qxF 'devices -l' "$tmp/calls-two"; then
    pass "the failure prints adb devices -l"
else
    fail "the failure did not print adb devices -l"
fi
if [ -s "$tmp/env-two" ]; then
    fail "the failed preflight wrote to GITHUB_ENV: $(cat "$tmp/env-two")"
else
    pass "the failed preflight writes nothing to GITHUB_ENV"
fi

echo "no device fails clearly"
run_require "$tmp/none" "$tmp/env-none" "$tmp/calls-none"
if [ "$last_status" -ne 0 ]; then
    pass "no device is refused"
else
    fail "no device succeeded"
fi
if printf '%s\n' "$output" | grep -qF '::error::adb sees no device'; then
    pass "the missing device is named"
else
    fail "the missing-device error is missing: $output"
fi
if [ -s "$tmp/env-none" ]; then
    fail "the empty preflight wrote to GITHUB_ENV: $(cat "$tmp/env-none")"
else
    pass "the empty preflight writes nothing to GITHUB_ENV"
fi

echo "a failed adb call fails the preflight"
run_require "$tmp/failing" "$tmp/env-failing" "$tmp/calls-failing" 1
if [ "$last_status" -ne 0 ]; then
    pass "a failed adb devices is refused"
else
    fail "a failed adb devices succeeded"
fi
if printf '%s\n' "$output" | grep -qF '::error::adb devices failed'; then
    pass "the adb failure is named"
else
    fail "the adb failure is not named: $output"
fi

echo "the e2e entry points use the shared preflight"
for entry in \
    "$root/.github/workflows/e2e-arm64.yml" \
    "$root/.github/scripts/emulator-ui.sh" \
    "$root/test/android-e2e.sh"; do
    name=${entry#"$root/"}
    if grep -qF 'test/adb-preflight.sh' "$entry" \
        && grep -qF 'adb_require_single_device' "$entry"; then
        pass "$name sources and calls the preflight"
    else
        fail "$name no longer sources and calls the preflight"
    fi
done

echo
if [ "$failures" -eq 0 ]; then
    echo "adb preflight checks passed"
else
    echo "$failures adb preflight check(s) failed"
fi
exit $((failures > 0))
