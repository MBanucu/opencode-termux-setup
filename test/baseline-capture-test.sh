#!/usr/bin/env bash
#
# Checks the baseline capture helper without a device.
#
#   bash test/baseline-capture-test.sh
#
# The helper itself is a host script: it installs two APKs and runs one
# instrumentation class per grid. This test puts a stub `adb` first on PATH and
# checks the parts that must be right before a phone is touched:
#
#   * --fraction, --native and --label select one combination;
#   * the default matrix has the four xterm/native starts;
#   * a bad fraction, boolean, label or option is exit 2;
#   * no authorised device, only an unauthorised one, or two devices without
#     --serial is refused (exit 3 for no device, exit 2 for the choice);
#   * a missing pull is exit 1, not a pass;
#   * four non-empty pulled files are the only successful end.
#
# No adb, emulator or device is used.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
script=$root/test/baseline-capture.sh
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

failures=0
pass() { printf '  ok    %s\n' "$1"; }
fail() {
    printf '  FAIL  %s\n' "$1"
    failures=$((failures + 1))
}

if [ ! -x "$script" ]; then
    fail "$script is missing or not executable"
    exit 1
fi

# A stub that only records that it was called; --list must not reach adb.
trap_bin=$tmp/trap-bin
mkdir -p "$trap_bin"
cat >"$trap_bin/adb" <<'STUB'
#!/usr/bin/env bash
echo "adb was called by a path that must not use it: $*" >&2
exit 99
STUB
chmod +x "$trap_bin/adb"

echo "the help text names the combination options"
help=$(PATH="$trap_bin:$PATH" bash "$script" --help 2>&1)
for option in --fraction --native --label --command --settle --serial --out --list; do
    if printf '%s' "$help" | grep -qF -- "$option"; then
        pass "--help documents $option"
    else
        fail "--help does not document $option"
    fi
done

echo "the default matrix is four xterm/native starts"
if ! matrix=$(PATH="$trap_bin:$PATH" bash "$script" --list 2>&1); then
    fail "--list failed without a device"
else
    pass "--list succeeds without adb"
    for entry in \
        "0.36 false xterm-80x29" \
        "0.55 false xterm-80x44" \
        "0.36 true native-80x29" \
        "0.55 true native-80x44"; do
        if printf '%s\n' "$matrix" | grep -qxF -- "$entry"; then
            pass "default matrix has: $entry"
        else
            fail "default matrix is missing: $entry"
        fi
    done
    rows=$(printf '%s\n' "$matrix" | grep -cE '^[0-9]' || true)
    if [ "$rows" -eq 4 ]; then
        pass "default matrix has four combinations"
    else
        fail "default matrix has $rows combinations, expected 4"
    fi
fi

echo "one combination is selected by the flags"
for args in \
    "--fraction 0.41|0.41 false xterm" \
    "--native true|0.55 true native" \
    "--fraction 0.42 --native true --label custom|custom"; do
    flags=${args%%|*}
    expected=${args#*|}
    if ! output=$(PATH="$trap_bin:$PATH" bash "$script" --list $flags 2>&1); then
        fail "--list $flags failed"
        continue
    fi
    if printf '%s\n' "$output" | grep -qF -- "$expected"; then
        pass "--list $flags selects '$expected'"
    else
        fail "--list $flags did not select '$expected': $output"
    fi
    count=$(printf '%s\n' "$output" | grep -cE '^[0-9]' || true)
    if [ "$count" -eq 1 ]; then
        pass "--list $flags selects exactly one combination"
    else
        fail "--list $flags selected $count combinations"
    fi
done

echo "bad arguments are refused"
expect_usage() {
    local label=$1
    shift
    local output status
    set +e
    output=$(PATH="$trap_bin:$PATH" bash "$script" --list "$@" 2>&1)
    status=$?
    set -e
    if [ "$status" -eq 2 ]; then
        pass "$label is exit 2"
    else
        fail "$label exited $status, expected 2: $output"
    fi
}

expect_usage "a non-numeric fraction" --fraction nope
expect_usage "a zero fraction" --fraction 0
expect_usage "a fraction above one" --fraction 1.5
expect_usage "an empty fraction" --fraction ""
expect_usage "an unknown native value" --native maybe
expect_usage "an empty native value" --native ""
expect_usage "a label with a path" --label ../escape
expect_usage "an empty label" --label ""
expect_usage "a missing fraction value" --fraction
expect_usage "a non-numeric settle" --settle soon
expect_usage "a negative settle" --settle -1
expect_usage "a settle above the cap" --settle 60001
expect_usage "an empty settle" --settle ""
expect_usage "a missing settle value" --settle
expect_usage "an unknown option" --frobnicate
expect_usage "an empty command" --command ""

make_stub() {
    local dir=$1 style=$2
    mkdir -p "$dir"
    {
        printf '#!/usr/bin/env bash\nset -u\n'
        case $style in
            none)
                cat <<'STUB'
if [ "${1:-}" = devices ]; then
    printf 'List of devices attached\n'
    exit 0
fi
echo "unexpected adb call: $*" >&2
exit 99
STUB
                ;;
            unauthorized)
                cat <<'STUB'
if [ "${1:-}" = devices ]; then
    printf 'List of devices attached\nfake-1\tunauthorized\n'
    exit 0
fi
echo "unexpected adb call: $*" >&2
exit 99
STUB
                ;;
            two)
                cat <<'STUB'
if [ "${1:-}" = devices ]; then
    printf 'List of devices attached\nfake-1\tdevice\nfake-2\tdevice\n'
    exit 0
fi
echo "unexpected adb call: $*" >&2
exit 99
STUB
                ;;
            missing-pull)
                cat <<'STUB'
if [ "${1:-}" = devices ]; then
    printf 'List of devices attached\nfake-1\tdevice\n'
    exit 0
fi
if [ "${1:-}" = -s ]; then shift 2; fi
case "${1:-}" in
    install) printf 'Success\n' ;;
    shell)
        case "$*" in
            *"am instrument"*) printf 'OK (1 test)\n' ;;
        esac
        ;;
    pull) echo "adb: error: remote object does not exist" >&2; exit 1 ;;
    *) exit 0 ;;
esac
STUB
                ;;
            capture)
                cat <<'STUB'
if [ "${1:-}" = devices ]; then
    printf 'List of devices attached\nfake-1\tdevice\n'
    exit 0
fi
if [ "${1:-}" = -s ]; then shift 2; fi
case "${1:-}" in
    install) printf 'Success\n' ;;
    shell)
        case "$*" in
            *"am instrument"*)
                if [ -n "${ADB_SHELL_LOG:-}" ]; then
                    printf '%s\n' "$*" >>"$ADB_SHELL_LOG"
                fi
                printf 'OK (1 test)\n'
                ;;
        esac
        ;;
    pull)
        remote=${2:-}; local_file=${3:-}
        case $remote in
            *.summary)
                printf 'label=fake surface=native fraction=0.4 resize={"cols":80,"rows":29} screen_bytes=10 screenshot_bytes=20 a11y_bytes=30 package=fake version=1 (1)\n' >"$local_file"
                ;;
            *) printf 'captured\n' >"$local_file" ;;
        esac
        ;;
    *) exit 0 ;;
esac
STUB
                ;;
        esac
    } >"$dir/adb"
    chmod +x "$dir/adb"
}

echo "a missing device is exit 3"
make_stub "$tmp/no-device" none
set +e
output=$(PATH="$tmp/no-device:$PATH" bash "$script" \
    --apk "$tmp/missing-app.apk" --test-apk "$tmp/missing-test.apk" 2>&1)
status=$?
set -e
if [ "$status" -eq 3 ] && printf '%s' "$output" | grep -qF 'no authorised adb device'; then
    pass "no device exits 3 with a clear message"
else
    fail "no device exited $status: $output"
fi

echo "an unauthorised device is exit 3"
make_stub "$tmp/unauthorised" unauthorized
set +e
output=$(PATH="$tmp/unauthorised:$PATH" bash "$script" 2>&1)
status=$?
set -e
if [ "$status" -eq 3 ] && printf '%s' "$output" | grep -qF 'not authorised'; then
    pass "an unauthorised device exits 3"
else
    fail "an unauthorised device exited $status: $output"
fi

echo "two devices without --serial are refused"
make_stub "$tmp/two-devices" two
set +e
output=$(PATH="$tmp/two-devices:$PATH" bash "$script" 2>&1)
status=$?
set -e
if [ "$status" -eq 2 ] && printf '%s' "$output" | grep -qF 'more than one authorised device'; then
    pass "two devices are exit 2 with a --serial hint"
else
    fail "two devices exited $status: $output"
fi

echo "a missing pull is exit 1, never a pass"
make_stub "$tmp/missing-pull" missing-pull
: >"$tmp/app.apk"
: >"$tmp/test.apk"
set +e
output=$(PATH="$tmp/missing-pull:$PATH" bash "$script" \
    --apk "$tmp/app.apk" --test-apk "$tmp/test.apk" \
    --fraction 0.4 --native true --label fake --out "$tmp/out-missing" 2>&1)
status=$?
set -e
if [ "$status" -eq 1 ] && printf '%s' "$output" | grep -qF 'missing capture'; then
    pass "a missing pull exits 1"
else
    fail "a missing pull exited $status: $output"
fi
if [ -e "$tmp/out-missing/baseline-fake.summary" ]; then
    fail "the failed run left a summary that could be read as evidence"
else
    pass "the failed run left no summary"
fi

echo "four non-empty pulls are the successful path"
make_stub "$tmp/capture" capture
: >"$tmp/shell.log"
set +e
output=$(ADB_SHELL_LOG="$tmp/shell.log" PATH="$tmp/capture:$PATH" bash "$script" \
    --apk "$tmp/app.apk" --test-apk "$tmp/test.apk" --settle 2500 \
    --fraction 0.4 --native true --label fake --out "$tmp/out-capture" 2>&1)
status=$?
set -e
if [ "$status" -eq 0 ] && printf '%s' "$output" | grep -qF '1 baseline capture(s)'; then
    pass "a complete capture exits 0"
else
    fail "a complete capture exited $status: $output"
fi
for ext in txt png xml summary; do
    local_file=$tmp/out-capture/baseline-fake.$ext
    if [ -s "$local_file" ]; then
        pass "pulled a non-empty baseline-fake.$ext"
    else
        fail "baseline-fake.$ext is missing or empty"
    fi
done
if printf '%s' "$output" | grep -qF 'resize={"cols":80,"rows":29}'; then
    pass "the summary is printed with its resize line"
else
    fail "the summary was not printed: $output"
fi
if grep -qF -- '-e settle 2500' "$tmp/shell.log"; then
    pass "the settle is forwarded to the instrumentation"
else
    fail "the settle was not forwarded: $(cat "$tmp/shell.log")"
fi

echo
if [ "$failures" -eq 0 ]; then
    echo "baseline capture checks passed"
else
    echo "$failures baseline capture check(s) failed"
fi
exit $((failures > 0))
