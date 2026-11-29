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
# device was chosen and refuse to test anything else.
serial=$(adb get-serialno | tr -d '\r')
case "$serial" in
  emulator-*) ;;
  *)
    echo "::error::no emulator device: adb get-serialno returned '$serial'"
    exit 1
    ;;
esac
abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
if [ "$abi" != x86_64 ]; then
  echo "::error::expected an x86_64 AVD, got '$abi'"
  exit 1
fi
echo "emulator $serial, abi $abi"

# Everything the device says while the suite runs, so a failure that does not
# reproduce on its own still has the window manager's and the system's account
# of it. Killing adb logcat on the way out flushes what is already buffered.
adb logcat -c >/dev/null 2>&1 || true
adb logcat -v threadtime >"$E2E_LOG_DIR/logcat.txt" 2>&1 &
logcat_pid=$!
trap 'kill "$logcat_pid" >/dev/null 2>&1 || true' EXIT

# The focus, keyguard and resumed-activity state at a named point. A node dump
# is empty both when nothing matches and when the accessibility service cannot
# see a window at all; this says which one it is.
capture_state() {
  local label=$1
  {
    echo "== $label =="
    adb shell dumpsys window |
      grep -E 'mCurrentFocus|mFocusedApp|mDreamingLockscreen|mKeyguardShowing|mShowingDream'
    adb shell dumpsys activity activities | grep -E 'ResumedActivity|topResumedActivity'
    adb shell dumpsys power | grep -E 'mWakefulness='
    adb shell uiautomator dump /sdcard/state.xml 2>&1
    adb shell cat /sdcard/state.xml 2>/dev/null | head -c 4000
  } >>"$E2E_LOG_DIR/device-state.txt" 2>&1 || true
}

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
e2e_phase "install Termux packages: util-linux coreutils (timeout ${PKG_INSTALL_TIMEOUT}s)"
e2e_run_bounded "$PKG_INSTALL_TIMEOUT" "Termux package install" \
  adb shell "run-as com.termux env \
  HOME=/data/data/com.termux/files/home \
  PREFIX=/data/data/com.termux/files/usr \
  PATH=/data/data/com.termux/files/usr/bin:/system/bin \
  DEBIAN_FRONTEND=noninteractive \
  bash -lc 'pkg update -y && pkg install -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confnew util-linux coreutils < /dev/null'"

if adb shell run-as com.termux test -e files/usr/bin/opencode; then
  echo "::error::opencode is installed; the ui-only job must not depend on it"
  exit 1
fi

# The script uses the emulator adb already lists and refuses to run the install
# group. Exact test counts are checked by the script.
capture_state "before the suite"
e2e_phase "run the ui-only instrumentation (per-phase timeout ${INSTRUMENT_TIMEOUT:-600}s)"
status=0
bash test/android-e2e.sh --ui-only --no-record || status=$?
capture_state "after the suite (exit $status)"
exit "$status"
