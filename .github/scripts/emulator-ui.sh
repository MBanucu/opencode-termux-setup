#!/usr/bin/env bash
# Hosted x86_64 ui-only emulator script.
#
# reactivecircus/android-emulator-runner splits its `script` input on newlines
# and runs every line as a separate `sh -c`, so variables and multi-line
# constructs cannot live in the workflow. Keep the whole script here and call
# it from `script:` as one command.

set -euo pipefail

root=$(cd "$(dirname "$0")/../.." && pwd)
# shellcheck source=../../test/e2e-timeout.sh
. "$root/test/e2e-timeout.sh"
# shellcheck source=../../test/adb-preflight.sh
. "$root/test/adb-preflight.sh"

# The `if: always()` upload reads this directory even when the instrumentation
# never starts, so create it and write the start marker before the first long
# call. A failure from here on leaves at least phase.log behind.
log_dir=${E2E_LOG_DIR:-}
if [ -z "$log_dir" ]; then
  if [ -n "${RUNNER_TEMP:-}" ]; then
    log_dir=$RUNNER_TEMP/e2e-logs
  else
    log_dir=$(mktemp -d)
  fi
fi
mkdir -p "$log_dir"
E2E_LOG_DIR=$log_dir
export E2E_LOG_DIR
e2e_phase "ui-only: start (log dir $E2E_LOG_DIR)"

# Each long call has its own wall-clock bound. The step's timeout-minutes is the
# backstop, not the first line of defence.
BOOTSTRAP_TIMEOUT=${BOOTSTRAP_TIMEOUT:-240}
PKG_INSTALL_TIMEOUT=${PKG_INSTALL_TIMEOUT:-900}
APK_INSTALL_TIMEOUT=${APK_INSTALL_TIMEOUT:-300}

# The action only runs this script once the emulator has booted, but say which
# device was chosen and refuse to test anything else. Exactly one transport is
# required: a second one would make a bare adb call ambiguous later, and the
# helper pins ANDROID_SERIAL for every command in this script.
adb_require_single_device || exit 1
serial=$ANDROID_SERIAL
case "$serial" in
  emulator-*) ;;
  *)
    echo "::error::no emulator device: adb selected '$serial'"
    exit 1
    ;;
esac
abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
if [ "$abi" != x86_64 ]; then
  echo "::error::expected an x86_64 AVD, got '$abi'"
  exit 1
fi
echo "emulator $serial, abi $abi"

# A UI suite cannot run with a system dialog in front. Android puts one up over
# an app that misses its input timeout, and a headless runner has nobody to
# press "Wait". android-emulator-runner dismisses the keyguard with
# `input keyevent 82` the moment the device reports booted; when the Pixel
# Launcher is still finishing its first boot, that event times out (the adb call
# took 8 s instead of 0.1 s on the run that exposed this), ActivityManager shows
# "Pixel Launcher isn't responding", and the dialog keeps mCurrentFocus for the
# rest of the run while the app under test draws behind it. UiAutomator then
# sees only the dialog, so bringToFront() fails with an empty screen: the
# ActivityTaskManager still reports the app as topResumed and Displayed, which
# is why this is not an app bug and a test retry cannot fix it.
#
# HIDE_ERROR_DIALOGS stops a new dialog from being shown; a real ANR still
# fails a test and stays in logcat. The broadcast closes one that is already
# up. If a dialog still owns the focus, stop before the suite and name it,
# instead of letting every test report "not in the foreground".
clear_system_dialogs() {
  adb shell settings put global hide_error_dialogs 1 >/dev/null 2>&1 || true
  # The documented way past the swipe keyguard; a synthesized MENU key is not.
  adb shell wm dismiss-keyguard >/dev/null 2>&1 || true
  adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true
  local focused=""
  for _ in $(seq 1 10); do
    focused=$(adb shell dumpsys window | tr -d '\r' | grep -m1 'mCurrentFocus=' || true)
    case "$focused" in
      *"Not Responding:"*|*"Application Error:"*) sleep 1 ;;
      *) break ;;
    esac
  done
  case "$focused" in
    *"Not Responding:"*|*"Application Error:"*)
      echo "::error::a system dialog still holds the focus: $focused"
      echo "::error::the UI suite would run behind it; nothing in it can pass"
      exit 1
      ;;
  esac
  echo "  focus: ${focused:-none}"
}

# What the device said while it booted, before android-e2e.sh clears the buffer
# for its timings: the launcher's ANR is decided there, and that log says why.
# The stream keeps the suite's own window and input history next to the test
# logs for a failure that the assertions cannot explain by themselves.
adb logcat -d -b all >"$E2E_LOG_DIR/logcat-boot.txt" 2>&1 || true
adb logcat -v threadtime >"$E2E_LOG_DIR/logcat.txt" 2>&1 &
logcat_pid=$!
trap 'kill "$logcat_pid" >/dev/null 2>&1 || true' EXIT

e2e_phase "dismiss the keyguard and any system dialog"
clear_system_dialogs

e2e_phase "install the Termux APK (timeout ${APK_INSTALL_TIMEOUT}s)"
e2e_run_bounded "$APK_INSTALL_TIMEOUT" "Termux APK install" \
  adb install -r -g "$RUNNER_TEMP/termux.apk"

# allow-external-apps has to exist before Termux first reads it. run-as is why
# the workflow fetches the debuggable build.
adb shell "run-as com.termux sh -c '
  mkdir -p files/home/.termux
  if ! grep -qx allow-external-apps=true files/home/.termux/termux.properties 2>/dev/null; then
    echo allow-external-apps=true >> files/home/.termux/termux.properties
  fi
'"

# First launch extracts the bundled bootstrap; wait for its bash. The loop is
# bounded even without timeout(1): 90 iterations of sleep 2.
e2e_phase "launch Termux and wait for the bootstrap (max ${BOOTSTRAP_TIMEOUT}s)"
adb shell am start -W -n com.termux/.app.TermuxActivity
e2e_run_bounded "$BOOTSTRAP_TIMEOUT" "Termux bootstrap wait" bash -c '
  for _ in $(seq 1 90); do
    adb shell run-as com.termux test -x files/usr/bin/bash 2>/dev/null && exit 0
    sleep 2
  done
  exit 1
'
if ! adb shell run-as com.termux test -x files/usr/bin/bash; then
  echo "::error::Termux bootstrap never produced files/usr/bin/bash"
  exit 1
fi

# The app wraps commands in `script` and resizes with `stty`; the base bootstrap
# does not guarantee them. No opencode, and no package from the opencode
# repository.
#
# Installs are non-interactive: the bootstrap's openssl is older than the one in
# the Termux repository, so `pkg install` moves it forward, and a conffile
# prompt for openssl.cnf has nobody to answer it here - it waits on stdin until
# the 90-minute timeout and then fails. DEBIAN_FRONTEND plus the dpkg options
# take the package's own file (this is a fresh bootstrap, so there is no local
# edit to keep), and </dev/null makes any prompt a no-op instead of a hang.
#
# The wall-clock bound runs on the host around the whole adb call on purpose:
# coreutils is what this command installs, so timeout(1) does not exist inside
# Termux yet. A hang fails here with exit 4 instead of reaching the step cap.
#
# A mirror can also answer while it is syncing (`unexpected size ... Mirror sync
# in progress?`). That is transient, so the install itself gets three tries
# inside this one bound: the retries share the wall clock instead of multiplying
# it. /system/bin/sleep is available before coreutils is installed.
e2e_phase "install Termux packages: util-linux coreutils (timeout ${PKG_INSTALL_TIMEOUT}s)"
e2e_run_bounded "$PKG_INSTALL_TIMEOUT" "Termux package install" \
  adb shell "run-as com.termux env \
  HOME=/data/data/com.termux/files/home \
  PREFIX=/data/data/com.termux/files/usr \
  PATH=/data/data/com.termux/files/usr/bin:/system/bin \
  DEBIAN_FRONTEND=noninteractive \
  bash -lc '
    attempt=1
    while :; do
      if pkg update -y && pkg install -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confnew util-linux coreutils < /dev/null; then
        exit 0
      fi
      if [ \"\$attempt\" -ge 3 ]; then
        echo \"Termux package install failed after 3 attempts\" >&2
        exit 1
      fi
      echo \"Termux package install attempt \$attempt failed; retrying in 20s\" >&2
      /system/bin/sleep 20
      attempt=\$((attempt + 1))
    done
  '"

if adb shell run-as com.termux test -e files/usr/bin/opencode; then
  echo "::error::opencode is installed; the ui-only job must not depend on it"
  exit 1
fi

# The script uses the emulator adb already lists and refuses to run the install
# group. Exact test counts are checked by the script.
#
# Checked again here: the Termux bootstrap runs for a minute on the same CPU,
# and it is the other place an already starting launcher can time out.
e2e_phase "check no system dialog came back"
clear_system_dialogs
e2e_phase "run the ui-only instrumentation (per-phase timeout ${INSTRUMENT_TIMEOUT:-600}s)"
# Recording is the default, so this job proves the screenstream path too: the
# suite itself fails if the run folder is incomplete.
bash test/android-e2e.sh --ui-only

# A recording that cannot be read is not evidence. Extract every milestone from
# the run it just wrote and keep the PNGs beside the logs the workflow uploads.
e2e_phase "check the screenstream run and extract its milestone frames"
# The suite names the exact folder it recorded into; the newest-directory guess
# is only for a run that stopped before it could write the file.
run_dir="$E2E_LOG_DIR/recording-path.txt"
if [ -s "$run_dir" ]; then
  run_dir=$(head -n 1 "$run_dir" || true)
else
  run_dir=$(ls -dt "$root"/test/recordings/*/ 2>/dev/null | head -n 1 || true)
  run_dir=${run_dir%/}
fi
if [ -z "$run_dir" ] || [ ! -d "$run_dir" ]; then
  echo "::error::the suite wrote no test/recordings/<run>/ folder" >&2
  exit 1
fi
python3 test/recording-check.py "$run_dir" --require-marks \
  | tee "$E2E_LOG_DIR/recording-check.txt"
python3 test/frames.py list "$run_dir" | tee "$E2E_LOG_DIR/milestones.txt"
python3 test/frames.py extract "$run_dir" --all --out "$E2E_LOG_DIR/frames"
frame_count=$(find "$E2E_LOG_DIR/frames" -name '*.png' | wc -l)
if [ "$frame_count" -lt 1 ]; then
  echo "::error::frames.py extracted no PNGs from $run_dir" >&2
  exit 1
fi
# The same run answers the work/latency question. One frame a second keeps the
# pass over a ten-minute run short; the analysis, not the frame rate, is checked.
python3 test/frames.py idle "$run_dir" --fps 1 --min 5 \
  | tee "$E2E_LOG_DIR/idle.txt"
