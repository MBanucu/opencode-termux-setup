#!/usr/bin/env bash
# shellcheck shell=bash
#
# Wall-clock bounds and timestamped phase markers for the e2e scripts.
#
# A hung call and a slow call look the same in the Actions log, and a bare
# timeout(1) exit 124 says nothing about which call stopped. These helpers print
# an ISO-8601 UTC marker per phase and turn a killed call into a named error with
# its own exit code:
#
#   1  a check failed (or an unclassified selector)
#   2  usage, including a malformed timeout value
#   3  a prerequisite is missing (adb, adb-connect, python-zeroconf)
#   4  a wall-clock timeout killed the call (E2E_TIMEOUT_EXIT)
#
# timeout(1) is coreutils. A bare Termux bootstrap does not have it before the
# package install, and the arm64 suite runs this from Termux, so probe it rather
# than assume: without it the bounded call runs unbounded and says so once. The
# workflow step's timeout-minutes is still the backstop there.
#
# Source this after `set -euo pipefail`; it defines no variables with names the
# scripts already use.

E2E_TIMEOUT_EXIT=4
E2E_TIMEOUT_BIN=$(command -v timeout || true)
_e2e_timeout_warned=false

# e2e_run_bounded <seconds> <what> <command...>
# Runs the command under timeout(1). On 124/137 (TERM/KILL) it prints a named
# error and exits 4; every other status is returned to the caller unchanged.
e2e_run_bounded() {
    local seconds=$1 what=$2 status=0
    shift 2
    case $seconds in
        ''|*[!0-9]*)
            echo "::error::invalid timeout '${seconds}' for ${what}" >&2
            exit 2
            ;;
    esac
    if [ "$seconds" -eq 0 ]; then
        echo "::error::timeout for ${what} must be greater than zero" >&2
        exit 2
    fi
    if [ -z "$E2E_TIMEOUT_BIN" ]; then
        if [ "$_e2e_timeout_warned" != true ]; then
            echo "::warning::timeout(1) is not available; ${what} runs without a wall-clock bound" >&2
            _e2e_timeout_warned=true
        fi
        "$@" || status=$?
    else
        "$E2E_TIMEOUT_BIN" "$seconds" "$@" || status=$?
    fi
    case $status in
        124|137)
            echo "::error::${what} exceeded ${seconds}s and was killed (exit ${E2E_TIMEOUT_EXIT})" >&2
            exit "$E2E_TIMEOUT_EXIT"
            ;;
    esac
    return "$status"
}

# e2e_phase <message>
# Prints and records one timestamped marker. The log is what the `if: always()`
# upload keeps when the step dies before instrumentation: it says how far the
# run got even when no test log exists yet.
e2e_phase() {
    local line
    line="$(date -u +%Y-%m-%dT%H:%M:%SZ) $*"
    printf '%s\n' "$line"
    if [ -n "${E2E_LOG_DIR:-}" ] && [ -d "$E2E_LOG_DIR" ]; then
        printf '%s\n' "$line" >>"$E2E_LOG_DIR/phase.log"
    fi
}
