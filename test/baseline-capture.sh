#!/usr/bin/env bash
#
# Captures the xterm and native terminal baselines into an output directory.
#
#   bash test/baseline-capture.sh [options]
#
# The terminal page is not exported, and Android 15 refuses `run-as am start`
# with `ActivityTaskManagerService.assertPackageMatchesCallingUid` because the
# activity would run as the shell UID. The capture therefore runs as an
# instrumentation test, which already has the app's UID:
#
#   adb shell am instrument -w -e class ...BaselineCaptureTest \
#     -e fraction ... -e native true|false -e label ... -e command ...
#
# This script installs both debug APKs, runs that test once per combination,
# pulls baseline-<label>.{txt,png,xml,summary} into --out, and fails if any of
# the four files is missing or empty. It is not a timing assertion.
#
# Options:
#   --fraction F      terminal_fraction for one combination (0 < F <= 1)
#   --native BOOL     true uses the native surface; false keeps xterm
#   --label STEM      file stem for one combination (default: xterm or native)
#   --command CMD     command the page runs (default: seq 1 200)
#   --settle MS       pause before the screenshot (default: 800); raise it for
#                     a TUI whose entry page draws after its first output
#   --serial SERIAL   the one authorised device to use
#   --apk PATH        app-debug.apk (default: the Gradle debug output)
#   --test-apk PATH   app-debug-androidTest.apk (default: the Gradle output)
#   --out DIR         where the baseline files land (default: test/out/baseline)
#   --list            print the combinations without touching a device
#   --help            this text
#
# Giving --fraction, --native or --label runs exactly that one combination.
# Without them the default matrix is four starts on an XPLORE 2:
#   xterm 80x29, xterm 80x44, native 80x29, native 80x44.
# The fractions are starting points. A native page reserves one row, so adjust
# its fraction until baseline-<label>.summary reports the rows the label names;
# rerun one combination with --fraction and the same --label.
#
# Needs Termux installed with allow-external-apps=true, and one authorised adb
# device. No device is exit 3, a bad option is exit 2, and a missing capture is
# exit 1 - never a pass.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
pkg=io.github.mbanucu.opencodesetup
test_pkg=$pkg.test
runner=$test_pkg/$pkg.RecordingTestRunner
class=$pkg.BaselineCaptureTest
apk=$root/android/app/build/outputs/apk/debug/app-debug.apk
test_apk=$root/android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
out=$root/test/out/baseline
serial=""
command="seq 1 200"
settle=800
fraction=""
native=""
label=""
fraction_set=false
native_set=false
label_set=false
list_only=false

# Fraction first, then the surface, then the file stem. The 0.36/0.55 starts
# are the xterm 29/44-row heights on a 1440x3200 phone at density 4; the native
# rows are measured and adjusted from its own summary.
default_matrix=(
    "0.36 false xterm-80x29"
    "0.55 false xterm-80x44"
    "0.36 true native-80x29"
    "0.55 true native-80x44"
)

usage() {
    sed -n '2,42p' "$0" | sed 's/^# \{0,1\}//'
}

usage_error() {
    printf '%s\n' "$*" >&2
    printf 'try --help\n' >&2
    exit 2
}

valid_fraction() {
    case $1 in
        ''|*[!0-9.]*) return 1 ;;
    esac
    # One number, optionally with a decimal part; awk does the range check so
    # 0, 0.0 and 1.5 are refused without a second shell pattern.
    [[ $1 =~ ^[0-9]+([.][0-9]+)?$ ]] || return 1
    awk -v f="$1" 'BEGIN { exit !(f > 0 && f <= 1) }'
}

valid_native() {
    [ "$1" = true ] || [ "$1" = false ]
}

valid_label() {
    [[ $1 =~ ^[A-Za-z0-9][A-Za-z0-9._-]*$ ]]
}

valid_settle() {
    case $1 in
        ''|*[!0-9]*) return 1 ;;
    esac
    [ "$1" -le 60000 ]
}

while [ $# -gt 0 ]; do
    case $1 in
        --fraction)
            [ $# -ge 2 ] || usage_error "--fraction needs a value"
            fraction=$2
            fraction_set=true
            shift 2
            ;;
        --native)
            [ $# -ge 2 ] || usage_error "--native needs true or false"
            native=${2,,}
            native_set=true
            shift 2
            ;;
        --label)
            [ $# -ge 2 ] || usage_error "--label needs a file stem"
            label=$2
            label_set=true
            shift 2
            ;;
        --command)
            [ $# -ge 2 ] || usage_error "--command needs a value"
            command=$2
            shift 2
            ;;
        --settle)
            [ $# -ge 2 ] || usage_error "--settle needs milliseconds"
            settle=$2
            shift 2
            ;;
        --serial)
            [ $# -ge 2 ] || usage_error "--serial needs a device serial"
            serial=$2
            shift 2
            ;;
        --apk)
            [ $# -ge 2 ] || usage_error "--apk needs a path"
            apk=$2
            shift 2
            ;;
        --test-apk)
            [ $# -ge 2 ] || usage_error "--test-apk needs a path"
            test_apk=$2
            shift 2
            ;;
        --out)
            [ $# -ge 2 ] || usage_error "--out needs a directory"
            out=$2
            shift 2
            ;;
        --list)
            list_only=true
            shift
            ;;
        --help|-h)
            usage
            exit 0
            ;;
        --*)
            usage_error "unknown option: $1"
            ;;
        *)
            usage_error "unexpected argument: $1"
            ;;
    esac
done

case $command in
    *[![:space:]]*) ;;
    *) usage_error "--command must not be empty" ;;
esac

valid_settle "$settle" \
    || usage_error "settle must be a whole number of milliseconds from 0 to 60000: '$settle'"

combos=()
if $fraction_set || $native_set || $label_set; then
    if $fraction_set; then
        valid_fraction "$fraction" \
            || usage_error "fraction must be greater than 0 and at most 1: '$fraction'"
    else
        fraction=0.55
    fi
    if $native_set; then
        valid_native "$native" \
            || usage_error "native must be true or false: '$native'"
    else
        native=false
    fi
    if $label_set; then
        valid_label "$label" \
            || usage_error "label is not a safe file stem: '$label'"
    else
        if [ "$native" = true ]; then label=native; else label=xterm; fi
    fi
    combos+=("$fraction $native $label")
else
    combos=("${default_matrix[@]}")
fi

for combo in "${combos[@]}"; do
    read -r f n l <<<"$combo"
    valid_fraction "$f" || usage_error "fraction must be greater than 0 and at most 1: '$f'"
    valid_native "$n" || usage_error "native must be true or false: '$n'"
    valid_label "$l" || usage_error "label is not a safe file stem: '$l'"
done

if $list_only; then
    printf '%s\n' "fraction native label"
    for combo in "${combos[@]}"; do
        printf '%s\n' "$combo"
    done
    exit 0
fi

if ! command -v adb >/dev/null 2>&1; then
    printf 'adb is missing: install Android platform-tools (pkg install android-tools)\n' >&2
    exit 3
fi

# Exactly one authorised device, or the serial the caller named. A second
# wireless transport is normal on the phone, so a bare script refuses rather
# than choosing one and capturing the wrong screen.
if [ -n "$serial" ]; then
    state=$(adb -s "$serial" get-state 2>/dev/null | tr -d '\r' || true)
    case $state in
        device) ;;
        *)
            printf 'no authorised device at %s (adb state: %s)\n' "$serial" "${state:-none}" >&2
            exit 3
            ;;
    esac
else
    devices=$(adb devices 2>/dev/null) || {
        printf 'adb devices failed\n' >&2
        exit 3
    }
    authorised=$(printf '%s\n' "$devices" | awk 'NR > 1 && $2 == "device" { print $1 }')
    count=$(printf '%s\n' "$authorised" | grep -c . || true)
    if [ "$count" -eq 0 ]; then
        unauthorised=$(printf '%s\n' "$devices" | awk 'NR > 1 && $2 == "unauthorized" { print $1 }')
        if [ -n "$unauthorised" ]; then
            printf 'the attached device is not authorised: %s\n' "$unauthorised" >&2
        else
            printf 'no authorised adb device\n' >&2
        fi
        exit 3
    fi
    if [ "$count" -gt 1 ]; then
        printf 'more than one authorised device; pass --serial (one of: %s)\n' "$authorised" >&2
        exit 2
    fi
    serial=$authorised
fi

for f in "$apk" "$test_apk"; do
    if [ ! -f "$f" ]; then
        printf 'missing %s (build the debug and androidTest APKs first)\n' "$f" >&2
        exit 3
    fi
done

mkdir -p "$out/logs"

install_apk() {
    local path=$1 package=$2 output
    if output=$(adb -s "$serial" install -r "$path" 2>&1); then
        printf '  %s installed\n' "$package"
        return 0
    fi
    case $output in
        *INSTALL_FAILED_UPDATE_INCOMPATIBLE*|*"signatures do not match"*)
            printf '  %s was signed differently; uninstalling it first\n' "$package"
            adb -s "$serial" uninstall "$package" >/dev/null 2>&1 || true
            if output=$(adb -s "$serial" install "$path" 2>&1); then
                printf '  %s installed\n' "$package"
                return 0
            fi
            ;;
    esac
    printf '%s\n' "$output" >&2
    return 1
}

printf '== install ==\n'
install_apk "$apk" "$pkg" || {
    printf 'could not install the app APK\n' >&2
    exit 1
}
install_apk "$test_apk" "$test_pkg" || {
    printf 'could not install the test APK\n' >&2
    exit 1
}
# Best effort: the test needs Termux's RUN_COMMAND permission, but a device that
# already granted it must not fail because pm grant refuses to repeat itself.
adb -s "$serial" shell "pm grant $pkg com.termux.permission.RUN_COMMAND" \
    >/dev/null 2>&1 || true

files=/sdcard/Android/data/$pkg/files

shell_quote() {
    printf "'%s'" "$(printf '%s' "$1" | sed "s/'/'\\\\''/g")"
}

run_one() {
    local f=$1 n=$2 l=$3 log
    log=$out/logs/baseline-$l.instrumentation.log
    printf '== %s (fraction %s, native %s) ==\n' "$l" "$f" "$n"

    # A capture left by an earlier run must not be pulled as this run's
    # evidence. The test also deletes its own files before it starts.
    adb -s "$serial" shell "rm -f '$files/baseline-$l.txt' \
        '$files/baseline-$l.png' '$files/baseline-$l.xml' \
        '$files/baseline-$l.summary'" >/dev/null 2>&1 || true

    local instrument
    instrument="am instrument -w --no-window-animation -e class $class"
    instrument+=" -e fraction $f -e native $n -e label $l -e settle $settle"
    instrument+=" -e command $(shell_quote "$command") $runner"
    adb -s "$serial" shell "$instrument" >"$log" 2>&1 || true

    if ! grep -qE '^OK \(1 test\)' "$log"; then
        printf '  no passing baseline run; instrumentation said:\n' >&2
        tail -20 "$log" >&2 || true
        return 1
    fi
    if grep -q 'INSTRUMENTATION_FAILED' "$log"; then
        printf '  instrumentation failed; see %s\n' "$log" >&2
        return 1
    fi

    local ext remote local_file
    for ext in txt png xml summary; do
        remote=$files/baseline-$l.$ext
        local_file=$out/baseline-$l.$ext
        rm -f "$local_file"
        if ! adb -s "$serial" pull "$remote" "$local_file" >/dev/null 2>&1; then
            printf '  missing capture %s\n' "$remote" >&2
            return 1
        fi
        if [ ! -s "$local_file" ]; then
            printf '  empty capture %s\n' "$local_file" >&2
            return 1
        fi
    done

    printf '  %s\n' "$(cat "$out/baseline-$l.summary")"
    printf '  files: %s/baseline-%s.{txt,png,xml,summary}\n' "$out" "$l"
}

failures=0
for combo in "${combos[@]}"; do
    read -r f n l <<<"$combo"
    if ! run_one "$f" "$n" "$l"; then
        failures=$((failures + 1))
    fi
done

if [ "$failures" -ne 0 ]; then
    printf '\n%d of %d baseline capture(s) failed; see %s/logs\n' \
        "$failures" "${#combos[@]}" "$out" >&2
    exit 1
fi

printf '\n%d baseline capture(s) in %s\n' "${#combos[@]}" "$out"
