#!/usr/bin/env bash
#
# Runs the instrumented end-to-end tests over adb against a connected device.
#
#   bash test/android-e2e.sh [app-debug.apk] [app-debug-androidTest.apk]
#   bash test/android-e2e.sh --ui-only                  # ui + pty, no installer
#   bash test/android-e2e.sh --only <class>[#method]    # one test, nothing else
#   bash test/android-e2e.sh --ui-only --only <class>   # one test, if it is ui/pty
#   bash test/android-e2e.sh --no-record                # skip the screen recording
#   bash test/android-e2e.sh --ui-only --list           # print the selection, no device
#
# The suite is split by dependency in test/e2e-groups.sh:
#
#   ui      app shell, consent, uninstall page, permission denial
#   pty     terminal/PTY behaviour; runs commands but installs nothing
#   install removes and reinstalls the real opencode package
#
# --ui-only runs ui and pty and refuses an install-dependent selection instead
# of silently skipping it. The install group needs aarch64 Termux and the real
# aarch64 package, so it cannot run on a hosted x86_64 emulator; see
# .github/workflows/emulator-ui.yml and .github/workflows/e2e-arm64.yml.
#
# Needs: adb in PATH and exactly one authorised device. A device adb already
# lists is used directly (an emulator); otherwise adb-harness discovers the
# wireless phone, which needs the e2e requirements installed once:
#
#   python3 -m venv test/.venv
#   test/.venv/bin/pip install -r test/requirements.txt
#
# A second transport is refused before anything is installed, and the selected
# serial is exported as ANDROID_SERIAL, so every adb command addresses that
# device instead of relying on the single-device default.
#
# Termux must be installed with allow-external-apps=true. `test-timings` is
# optional too: from test/requirements.txt, it only adds the history in
# test/.timings.db and the estimate. Without it the tests still pass.
#
# Set E2E_LOG_DIR to keep each phase's instrumentation output in that directory
# (CI uploads it). The recording goes to test/recordings/<run>/ through
# screenstream: run.json, screen.mp4, screen.frames.csv and the UI recorder's
# files, as docs and test/record.py describe. The pinned screenstream APK is
# downloaded once into test/.cache/ (or named by SCREENSTREAM_APK); --no-record
# skips the recording and needs neither the APK nor screenstream-client.
#
# Set INSTRUMENT_TIMEOUT (seconds, default 600) to bound each
# `adb shell am instrument -w` call; APK_INSTALL_TIMEOUT (default 180) bounds
# each install. A timeout prints a named error and exits 4, distinct from 1
# (check failed), 2 (usage) and 3 (missing prerequisite). The bounds need
# timeout(1); without it the calls run unbounded and the script says so once.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
# shellcheck source=test/e2e-groups.sh
. "$root/test/e2e-groups.sh"
# shellcheck source=test/e2e-timeout.sh
. "$root/test/e2e-timeout.sh"
# shellcheck source=test/adb-preflight.sh
. "$root/test/adb-preflight.sh"

INSTRUMENT_TIMEOUT=${INSTRUMENT_TIMEOUT:-600}
APK_INSTALL_TIMEOUT=${APK_INSTALL_TIMEOUT:-180}
for value in "$INSTRUMENT_TIMEOUT" "$APK_INSTALL_TIMEOUT"; do
    case $value in
        ''|*[!0-9]*)
            echo "timeouts must be whole seconds, got '$value'" >&2
            exit 2
            ;;
    esac
    [ "$value" -gt 0 ] || {
        echo "timeouts must be greater than zero, got '$value'" >&2
        exit 2
    }
done

# The run is recorded to test/recordings/<run>/ unless --no-record is given.
record=true
ui_only=false
list_only=false
only=""
apk=""
test_apk=""
positionals=()

usage() {
    # The usage block is the file header, up to the script's own set line.
    sed -n '3,/^set -euo pipefail$/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'
}

while [ $# -gt 0 ]; do
    case $1 in
        --no-record) record=false; shift ;;
        --ui-only) ui_only=true; shift ;;
        --list) list_only=true; shift ;;
        --only)
            [ -n "${2:-}" ] || { echo "--only needs a class or class#method" >&2; exit 2; }
            only=$2
            shift 2 ;;
        --help|-h) usage; exit 0 ;;
        --*)
            echo "unknown option: $1 (try --help)" >&2
            exit 2 ;;
        *)
            positionals+=("$1")
            shift ;;
    esac
done

if [ "${#positionals[@]}" -gt 2 ]; then
    echo "expected at most two APKs, got ${#positionals[@]} (try --help)" >&2
    exit 2
fi
apk=${positionals[0]:-$root/android/app/build/outputs/apk/debug/app-debug.apk}
test_apk=${positionals[1]:-$root/android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk}
pkg=io.github.mbanucu.opencodesetup
runner=$pkg.test/io.github.mbanucu.opencodesetup.RecordingTestRunner
timings=""
timings_db=$root/test/.timings.db

# --- selection ---------------------------------------------------------------
# `--only` may name a class or one method of it. Every class has to be in
# test/e2e-groups.sh: an unclassified name is a typo or a new test that nobody
# placed in a group, and either would otherwise run nothing and look green.
if [ -n "$only" ]; then
    IFS=, read -r -a selectors <<<"$only"
    for selector in "${selectors[@]}"; do
        class=$(e2e_class_of "$selector")
        group=$(e2e_group_of_class "$class")
        if [ "$group" = unknown ]; then
            echo "--only $selector is not classified in test/e2e-groups.sh" >&2
            echo "add the class to a group before selecting it directly" >&2
            exit 2
        fi
        if $ui_only && e2e_is_install_group "$group"; then
            echo "--ui-only refuses $selector: it is in the '$group' group and" >&2
            echo "needs opencode or the installer, which a hosted x86_64 emulator" >&2
            echo "cannot run. Use the self-hosted android-arm64 full suite instead." >&2
            exit 2
        fi
    done
fi

# The phases in the order they run. Each entry is a class list for `-e class`,
# its log, the permission action around it, and the exact runner summary a
# success must show. Empty expect means "one or more tests, whatever --only
# selected".
phase_label=()
phase_group=()
phase_classes=()
phase_log=()
phase_perm=()
phase_expect=()
add_phase() {
    phase_label+=("$1")
    phase_group+=("$2")
    phase_classes+=("$3")
    phase_log+=("$4")
    phase_perm+=("$5")
    phase_expect+=("$6")
}

if [ -n "$only" ]; then
    add_phase "one test ($only)" "$(e2e_group_of_class "$(e2e_class_of "$only")")" \
        "$only" "single.log" grant ""
elif $ui_only; then
    add_phase "setup pages (no installer)" ui \
        "$(e2e_class_list "${E2E_SETUP_UI_CLASSES[@]}")" "setup-ui.log" grant "OK (5 tests)"
    add_phase "terminal behaviour (heights, PTY size, rendering, native input)" pty \
        "$(e2e_class_list "${E2E_PTY_CLASSES[@]}")" "terminal.log" none "OK (21 tests)"
    add_phase "denial path (permission revoked, separate run)" ui \
        "$(e2e_class_list "${E2E_DENIAL_CLASSES[@]}")" "denial.log" revoke "OK (1 test)"
else
    add_phase "setup pages (no installer)" ui \
        "$(e2e_class_list "${E2E_SETUP_UI_CLASSES[@]}")" "setup-ui.log" grant "OK (5 tests)"
    add_phase "install flow (real opencode package)" install \
        "$(e2e_class_list "${E2E_INSTALL_CLASSES[@]}")" "install.log" grant "OK (3 tests)"
    add_phase "terminal behaviour (heights, PTY size, rendering, native input)" pty \
        "$(e2e_class_list "${E2E_PTY_CLASSES[@]}")" "terminal.log" none "OK (21 tests)"
    add_phase "denial path (permission revoked, separate run)" ui \
        "$(e2e_class_list "${E2E_DENIAL_CLASSES[@]}")" "denial.log" revoke "OK (1 test)"
fi

# The invariant that makes --ui-only honest: no install-dependent phase can be
# in the plan, even after an edit to the block above.
if $ui_only; then
    for group in "${phase_group[@]}"; do
        if e2e_is_install_group "$group"; then
            echo "internal error: --ui-only selected an install-dependent phase" >&2
            exit 1
        fi
    done
fi

if $list_only; then
    if $ui_only; then echo "mode: ui-only"; else echo "mode: full"; fi
    for i in "${!phase_label[@]}"; do
        echo "phase: ${phase_label[$i]}"
        echo "  group: ${phase_group[$i]}"
        echo "  log: ${phase_log[$i]}"
        echo "  expect: ${phase_expect[$i]:-one-or-more}"
        echo "  classes: ${phase_classes[$i]}"
    done
    exit 0
fi

for f in "$apk" "$test_apk"; do
    [ -f "$f" ] || { echo "missing $f (build it first)" >&2; exit 1; }
done

# Timings are a convenience: the tests run and pass as before without them.
timing=false

# --- adb connection -----------------------------------------------------------
# Discovery and reconnection belong to adb-harness, installed from
# test/requirements.txt. Use this repository's venv when it exists, otherwise a
# console script already on PATH (pipx, a system install).
harness_bin() {
    if [ -x "$root/test/.venv/bin/$1" ]; then
        printf '%s\n' "$root/test/.venv/bin/$1"
    elif command -v "$1" >/dev/null 2>&1; then
        command -v "$1"
    else
        return 1
    fi
}

# The timing history is the published `test-timings`, pinned in
# test/requirements.txt. There is deliberately no copy under test/.
timings=$(harness_bin test-timings || true)
if [ -n "$timings" ]; then
    timing=true
fi

if ! command -v adb >/dev/null 2>&1; then
    echo "adb is missing: install Android platform-tools (pkg install android-tools)" >&2
    exit 3
fi

# True when adb already has an authorised device (adb_has_device in
# test/adb-preflight.sh). A hosted emulator is in this state before the script
# starts; the wireless phone usually is not, so it still goes through discovery
# below.

# Keep what each phase printed when CI or a debugging run asks for it. The
# directory is created before the connect so a failure there still leaves the
# start marker for the `if: always()` upload.
log_dir=${E2E_LOG_DIR:-}
if [ -n "$log_dir" ]; then
    mkdir -p "$log_dir"
    # A log from a previous full run would make a ui-only run look as if it had
    # executed the install phase; the workflow checks for exactly that file.
    rm -f "$log_dir/setup-ui.log" "$log_dir/install.log" "$log_dir/terminal.log" \
        "$log_dir/denial.log" "$log_dir/single.log"
fi
if [ -n "$only" ]; then
    mode="one test ($only)"
elif $ui_only; then
    mode=ui-only
else
    mode=full
fi
e2e_phase "android-e2e: start, mode $mode (instrument timeout ${INSTRUMENT_TIMEOUT}s)"

echo "== connect =="
if ! adb_has_device; then
    if ! adb_connect=$(harness_bin adb-connect); then
        echo "adb-connect is missing. Install the e2e requirements once:" >&2
        echo "  python3 -m venv test/.venv" >&2
        echo "  test/.venv/bin/pip install -r test/requirements.txt" >&2
        exit 3
    fi

    # adb-connect needs zeroconf for every discovery run. Check it here so a
    # missing python package gets its own message: adb-harness 0.2.3 still
    # reports it as "no service" (exit 1), while exit 3 is reserved for exactly
    # this case.
    harness_python=$(head -n 1 "$adb_connect" | sed 's/^#!//; s/[[:space:]].*//')
    [ -x "$harness_python" ] || harness_python=python3
    if ! "$harness_python" -c 'import zeroconf' >/dev/null 2>&1; then
        echo "python-zeroconf is missing from $harness_python." >&2
        echo "Install the e2e requirements once:" >&2
        echo "  test/.venv/bin/pip install -r test/requirements.txt" >&2
        exit 3
    fi

    # Exit codes: 0 connected, 1 no service, 2 usage, 3 missing prerequisite.
    # Branch on them so "Wireless debugging is off" and "zeroconf is not
    # installed" cannot be mistaken for each other.
    if "$adb_connect" --timeout 8; then
        :
    else
        status=$?
        case $status in
            2) echo "adb-connect rejected its arguments (exit 2)" >&2 ;;
            3) echo "adb-connect is missing a prerequisite (exit 3)" >&2 ;;
            *) echo "no adb device: turn Wireless debugging on and run this again" >&2 ;;
        esac
        exit "$status"
    fi
fi

# Zero or several transports is a prerequisite failure, not a test failure: a
# second stale transport used to pass discovery and fail later as "more than one
# device/emulator". The helper also exports ANDROID_SERIAL for the rest of the
# run.
adb_require_single_device || exit 3

adb wait-for-device

new_log() {
    if [ -n "$log_dir" ]; then
        printf '%s/%s\n' "$log_dir" "$1"
    else
        mktemp
    fi
}

echo "== device =="
echo "  serial: $(adb get-serialno 2>/dev/null || echo unknown)"
echo "  release: $(adb shell getprop ro.build.version.release | tr -d '\r')"
echo "  abi: $(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
if [ -n "$log_dir" ]; then
    adb devices -l >"$log_dir/adb-devices.txt" 2>&1 || true
    adb shell getprop >"$log_dir/getprop.txt" 2>&1 || true
fi

echo "== install =="
# Installing over the previous build is the normal case and costs well under a
# second for both APKs. CI signs every run with a fresh debug keystore, so an app
# installed from an earlier artifact cannot be upgraded in place and adb refuses
# with INSTALL_FAILED_UPDATE_INCOMPATIBLE: that is the one case worth starting
# from a clean package.
install_apk() {
    local path=$1 package=$2 output status=0
    output=$(e2e_run_bounded "$APK_INSTALL_TIMEOUT" "install $package" \
        adb install -r "$path" 2>&1) || status=$?
    if [ "$status" -eq 0 ]; then
        echo "  $package installed over the previous build"
        return 0
    fi
    if [ "$status" -eq "$E2E_TIMEOUT_EXIT" ]; then
        printf '%s\n' "$output" >&2
        exit "$E2E_TIMEOUT_EXIT"
    fi
    case "$output" in
        *INSTALL_FAILED_UPDATE_INCOMPATIBLE*|*"signatures do not match"*)
            echo "  $package was signed differently; reinstalling it from scratch"
            adb uninstall "$package" >/dev/null 2>&1 || true
            status=0
            output=$(e2e_run_bounded "$APK_INSTALL_TIMEOUT" "reinstall $package" \
                adb install "$path" 2>&1) || status=$?
            if [ "$status" -eq "$E2E_TIMEOUT_EXIT" ]; then
                printf '%s\n' "$output" >&2
                exit "$E2E_TIMEOUT_EXIT"
            fi
            [ "$status" -eq 0 ] || { printf '%s\n' "$output" >&2; return 1; }
            ;;
        *)
            printf '%s\n' "$output" >&2
            return 1
            ;;
    esac
}

e2e_phase "install the app APK (timeout ${APK_INSTALL_TIMEOUT}s)"
install_apk "$apk" "$pkg"
e2e_phase "install the test APK (timeout ${APK_INSTALL_TIMEOUT}s)"
install_apk "$test_apk" "$pkg.test"

# mktemp honours TMPDIR: Termux has no writable /tmp, so a hard-coded path made
# tee fail and took the whole run down before the second class.
timing_log=$(new_log timing.log)
run_id=$(date +%s)
logcat_pid=""
watcher_pid=""

cleanup() {
    [ -n "$watcher_pid" ] && kill "$watcher_pid" >/dev/null 2>&1 || true
    [ -n "$logcat_pid" ] && kill "$logcat_pid" >/dev/null 2>&1 || true
    # Also on a failure: the recording is worth more then, not less.
    stop_recording
}
trap 'exit 130' INT
trap 'exit 143' TERM
trap cleanup EXIT

if $timing; then
    # One stream for the whole session; each test logs its own duration.
    adb shell logcat -c >/dev/null 2>&1 || true
    adb logcat -s OpencodeSetup:I > "$timing_log" 2>/dev/null &
    logcat_pid=$!
fi

estimate() {
    "$timings" eta --class "$1" --run "$run_id" --log "$timing_log" \
        --db "$timings_db" 2>/dev/null || true
}

predict() {
    # A run id that never executes, so every test counts as still to come.
    "$timings" eta --class "$1" --run "plan-$run_id" --db "$timings_db" \
        2>/dev/null || true
}

start_estimates() {
    $timing || return 0
    ( while :; do estimate "$1"; sleep 5; done ) &
    watcher_pid=$!
}

stop_estimates() {
    [ -n "$watcher_pid" ] && kill "$watcher_pid" >/dev/null 2>&1 || true
    watcher_pid=""
}

# Runs one instrumentation class, printing the estimate from history while it
# runs and recording afterwards what each test actually took. The result is
# judged by the caller from the runner's own output.
run_phase() {
    local class=$1 log=$2 label=${3:-$1} started
    start_estimates "$class"
    started=$(date +%s)
    e2e_phase "$label: instrumentation starts (timeout ${INSTRUMENT_TIMEOUT}s)"
    # Window animations are pure wall clock for a test that taps and waits:
    # the flag covers the activities this run starts, and nothing else.
    #
    # The bound wraps `bash -c` around the pipeline on purpose: timeout(1) has
    # to see the whole `adb | tee`, because killing adb alone would leave tee
    # waiting on the pipe and still hold the step. A non-timeout adb failure is
    # left to the caller's summary assertion, as before.
    e2e_run_bounded "$INSTRUMENT_TIMEOUT" "$label instrumentation" \
        bash -c '
            set -o pipefail
            adb shell am instrument -w --no-window-animation \
                -e class "$1" -e runId "$2" "$3" \
                | tee "$4"
        ' _ "$class" "$run_id" "$runner" "$log" || true
    stop_estimates
    # What the phase cost, so the quiet stretches in the recording have a number
    # next to them instead of only a span.
    echo "  $label in $(( $(date +%s) - started ))s"
    if $timing; then
        "$timings" record --log "$timing_log" --run "$run_id" --db "$timings_db" \
            || true
    fi
}

# --- recording ---------------------------------------------------------------
# One screenstream run folder, not a raw capture file: the pinned APK records
# the MP4 and opens the UI recorder, and the run helper writes run.json and the
# frame sidecar. TestMilestones marks a moment with one ui_marker control call
# from the instrumentation; the reply's device_ns is the milestone's position,
# so the only clock is the recording's. Nothing is extracted during the run -
# test/frames.py does that on demand.
recording=""
recording_saved=""
recording_pid=""
recording_tmp=""
milestone_log=""
milestone_pid=""

# The venv from test/requirements.txt is where screenstream-client lives; a
# system install is a fine fallback for a machine that already has it.
record_python() {
    if [ -x "$root/test/.venv/bin/python" ]; then
        printf '%s\n' "$root/test/.venv/bin/python"
    else
        command -v python3
    fi
}

start_recording() {
    $record || return 0
    local python apk serial
    python=$(record_python) || {
        echo "cannot record: no python3" >&2
        exit 3
    }
    if ! "$python" -c 'import screenstream_client.run' >/dev/null 2>&1; then
        echo "cannot record: screenstream-client is not installed in $python" >&2
        echo "  python3 -m venv test/.venv" >&2
        echo "  test/.venv/bin/pip install -r test/requirements.txt" >&2
        exit 3
    fi
    if ! apk=$(bash "$root/test/screenstream-apk.sh"); then
        echo "cannot record: the pinned screenstream APK is not available" >&2
        exit 3
    fi

    recording=$root/test/recordings/$(date +%s)
    mkdir -p "$recording"
    if [ -n "${E2E_LOG_DIR:-}" ]; then
        # The exact folder, not the newest one: CI reads this instead of
        # guessing, and a failed attempt cannot shadow a later run.
        printf '%s\n' "$recording" > "$E2E_LOG_DIR/recording-path.txt"
    fi
    recording_tmp=$(mktemp -d)
    milestone_log=$recording_tmp/milestones.log

    # A cleared buffer: a milestone from an earlier run would otherwise be read
    # back as if it belonged to this one. The final merge reads this file after
    # the tests, not the live stream, so no line is lost at teardown.
    adb logcat -c >/dev/null 2>&1 || true
    adb logcat -s OpencodeSetup:I > "$milestone_log" 2>/dev/null &
    milestone_pid=$!

    serial=$(adb get-serialno 2>/dev/null | tr -d '\r' || true)
    local serial_args=()
    if [ -n "$serial" ] && [ "$serial" != unknown ]; then
        serial_args=(--serial "$serial")
    fi
    "$python" "$root/test/record.py" run \
        --out "$recording" --apk "$apk" "${serial_args[@]}" \
        --marks-log "$milestone_log" \
        --ready "$recording_tmp/ready" --stop "$recording_tmp/stop" \
        >"$recording_tmp/recorder.log" 2>&1 &
    recording_pid=$!

    # Run.start() installs the pinned APK, grants the projection, waits for the
    # first frame and opens ui_record. A failure here is a named prerequisite,
    # not a suite that quietly ran without evidence.
    for _ in $(seq 1 900); do
        [ -s "$recording_tmp/ready" ] && break
        kill -0 "$recording_pid" 2>/dev/null || break
        sleep 0.2
    done
    if [ "$(head -n 1 "$recording_tmp/ready" 2>/dev/null || true)" != ok ]; then
        tail -20 "$recording_tmp/recorder.log" >&2 || true
        # SIGINT lets record.py's start() error path put the app-op and the
        # accessibility settings back; SIGTERM is the fallback.
        kill -INT "$recording_pid" >/dev/null 2>&1 || true
        for _ in $(seq 1 50); do
            kill -0 "$recording_pid" 2>/dev/null || break
            sleep 0.2
        done
        kill -TERM "$recording_pid" >/dev/null 2>&1 || true
        wait "$recording_pid" >/dev/null 2>&1 || true
        [ -n "$milestone_pid" ] && kill "$milestone_pid" >/dev/null 2>&1 || true
        [ -n "$milestone_pid" ] && wait "$milestone_pid" >/dev/null 2>&1 || true
        milestone_pid=""
        rm -rf "$recording_tmp"
        recording_tmp=""
        recording=""
        echo "recording did not start; the screenstream prerequisite is above" >&2
        exit 3
    fi
    echo "recording to $recording"
}

stop_recording() {
    [ -n "$recording" ] || return 0
    local saved=$recording
    recording=""
    recording_saved=$saved

    # The live watcher is only a backstop; the dump below is the log the merge
    # reads, taken after the tests so a buffered line cannot be lost.
    [ -n "$milestone_pid" ] && kill "$milestone_pid" >/dev/null 2>&1 || true
    [ -n "$milestone_pid" ] && wait "$milestone_pid" >/dev/null 2>&1 || true
    milestone_pid=""
    if [ -n "$milestone_log" ]; then
        # Append, do not replace: a long run can rotate its earliest marks out
        # of the ring buffer, and the live file already holds them. The merge
        # deduplicates the lines the dump repeats.
        adb logcat -d -s OpencodeSetup:I >> "$milestone_log" 2>/dev/null || true
    fi

    if [ -n "$recording_pid" ]; then
        : > "$recording_tmp/stop"
        # Finalising and pulling the MP4 and the UI directory can take minutes
        # on a phone over wireless adb; give the helper room before escalating.
        for _ in $(seq 1 900); do
            kill -0 "$recording_pid" 2>/dev/null || break
            sleep 0.2
        done
        if kill -0 "$recording_pid" 2>/dev/null; then
            echo "recording is still finalising after 180s; interrupting it" >&2
            kill -INT "$recording_pid" >/dev/null 2>&1 || true
            for _ in $(seq 1 50); do
                kill -0 "$recording_pid" 2>/dev/null || break
                sleep 0.2
            done
            kill -TERM "$recording_pid" >/dev/null 2>&1 || true
            for _ in $(seq 1 25); do
                kill -0 "$recording_pid" 2>/dev/null || break
                sleep 0.2
            done
            kill -KILL "$recording_pid" >/dev/null 2>&1 || true
        fi
        wait "$recording_pid" >/dev/null 2>&1 || true
        recording_pid=""
    fi

    # A recorder interrupted by the same signal that stopped the suite may have
    # merged before the logcat dump landed. Merge again: the operation only adds
    # marks it has not seen, so this is the one that sees the complete log.
    if [ -f "$saved/run.json" ] && [ -s "$milestone_log" ]; then
        python3 "$root/test/record.py" merge "$saved/run.json" "$milestone_log" \
            >/dev/null 2>&1 || true
    fi

    if [ ! -f "$saved/run.json" ]; then
        echo "the run folder has no run.json; the recorder said:" >&2
        tail -20 "$recording_tmp/recorder.log" >&2 || true
    fi
    rm -rf "$recording_tmp"
    recording_tmp=""
    echo "  recording: $saved"
}

start_recording

$timing || echo "(test-timings not installed: no timing history this run)"

# The phases are the same code path for a full run, --ui-only and --only. What
# differs is only which classes the plan above put in them.
#
# A failed phase does not stop the plan. The denial path is its own
# instrumentation run, and leaving it unrun made a terminal failure look like a
# missing denial.log as well. Remember the failure, finish the remaining phases
# so the coverage is complete, and exit non-zero after the evidence is saved.
phase_failed=false
for i in "${!phase_label[@]}"; do
    label=${phase_label[$i]}
    classes=${phase_classes[$i]}
    log=$(new_log "${phase_log[$i]}")
    expect=${phase_expect[$i]}

    case ${phase_perm[$i]} in
        grant)
            # A single test starts the way the phases do; the grant does not
            # change in between, so repeating it is harmless.
            adb shell "pm grant $pkg com.termux.permission.RUN_COMMAND" >/dev/null 2>&1 || true
            ;;
        revoke)
            # Revoking a dangerous permission kills the target process, hence a
            # run of its own for the denial path.
            adb shell "pm revoke $pkg com.termux.permission.RUN_COMMAND" >/dev/null 2>&1 || true
            ;;
    esac

    e2e_phase "phase $label: start (${expect:-one or more tests} expected)"
    echo "== $label =="
    if $timing && [ -n "$expect" ]; then
        predict "$classes"
    fi
    run_phase "$classes" "$log" "$label"

    if [ -n "$expect" ]; then
        # The exact summary is the point: a class that matched nothing reports
        # "OK (0 tests)" or a different count, and that must be a failure.
        if ! grep -qF "$expect" "$log"; then
            echo "$label FAILED: expected '$expect'" >&2
            tail -20 "$log" >&2 || true
            phase_failed=true
        fi
    elif ! grep -qE '^OK \([1-9][0-9]* tests?\)' "$log"; then
        echo "$label FAILED: no test ran" >&2
        tail -20 "$log" >&2 || true
        phase_failed=true
    fi
done

# Put the device back the way the run found it: the denial phase revoked the
# permission, and leaving it revoked makes the next manual tap ask for it again.
adb shell "pm grant $pkg com.termux.permission.RUN_COMMAND" >/dev/null 2>&1 || true

stop_recording

# A recorded run is only evidence if it is the artifact the docs promise. On a
# `--only` selection a class may mark nothing, so only the structure is checked.
if [ -n "$recording_saved" ]; then
    check_args=()
    [ -n "$only" ] || check_args+=(--require-marks)
    if ! python3 "$root/test/recording-check.py" "$recording_saved" "${check_args[@]}"; then
        echo "the screenstream run is incomplete: $recording_saved" >&2
        exit 1
    fi
fi

if $phase_failed; then
    echo "one or more phases failed; their logs are above" >&2
    exit 1
fi

echo
if [ -n "$only" ]; then
    echo "one test passed"
elif $ui_only; then
    echo "ui/pty suite passed (install group not run)"
else
    echo "full suite passed (ui, pty and the real install flow)"
fi

if $timing; then
    echo
    echo "== timings (test/.timings.db) =="
    "$timings" history --db "$timings_db" || true
    echo
    echo "== where the time went (test/.timings.db) =="
    "$timings" steps --db "$timings_db" --run "$run_id" || true
fi

if [ -n "$recording_saved" ]; then
    echo
    echo "frames come out of the run folder on demand:"
    echo "  python3 test/frames.py list $recording_saved"
    echo "  python3 test/frames.py extract $recording_saved --out $recording_saved/frames"
fi
