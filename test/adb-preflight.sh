#!/usr/bin/env bash
#
# Shared adb device preflight for the e2e runs.
#
# Sourced, not executed. `adb devices` lists every transport, and an attached
# phone can appear twice: its USB serial plus a stale 127.0.0.1:5555 from an
# earlier wireless-debugging session. A bare `adb` command then fails with
# "more than one device/emulator", often in a later step whose message does not
# name the cause. These functions select the one authorised transport before
# the suite touches the device.
#
#   adb_parse_device_serials   parse `adb devices` output read from stdin
#   adb_has_device             true when at least one transport is authorised
#   adb_require_single_device  select the only transport, export ANDROID_SERIAL,
#                              and fail on zero or several devices
#
# adb honours ANDROID_SERIAL, so later adb commands in this process - and,
# through $GITHUB_ENV, in later workflow steps - address exactly the selected
# transport instead of relying on the single-device default.
#
# shellcheck shell=bash

# Print one serial per line for transports in the `device` state. Ignore the
# header, blank lines, daemon chatter and every other state (`offline`,
# `unauthorized`, ...). A `-l` line carries product/model fields after the
# state; only the first two fields are read. Carriage returns are removed so a
# CRLF `adb devices` from another adb build parses the same way.
adb_parse_device_serials() {
    awk '
        { sub(/\r$/, "") }
        /^[[:space:]]*$/ { next }
        /^List of devices attached/ { next }
        /^\* / { next }
        $2 == "device" { print $1 }
    '
}

# True when adb already lists at least one authorised transport. A failed adb
# call is not a device.
adb_has_device() {
    local devices serials
    devices=$(adb devices 2>/dev/null) || return 1
    serials=$(printf '%s\n' "$devices" | adb_parse_device_serials)
    [ -n "$serials" ]
}

# Require exactly one authorised transport and pin it for subsequent adb
# commands. On zero or several, print the full device list (including transport
# ids) and return non-zero before any install or test runs. When GITHUB_ENV is
# set - Actions sets it in every step - also export the serial to the later
# steps of the job.
adb_require_single_device() {
    local devices serials count serial
    if ! devices=$(adb devices 2>&1); then
        printf '%s\n' "$devices" >&2
        printf '::error::adb devices failed\n' >&2
        return 1
    fi

    serials=$(printf '%s\n' "$devices" | adb_parse_device_serials)
    count=$(printf '%s\n' "$serials" | grep -c . || true)
    if [ "$count" -ne 1 ]; then
        printf '%s\n' "$devices" >&2
        printf 'adb devices -l:\n' >&2
        adb devices -l 1>&2 || true
        if [ "$count" -eq 0 ]; then
            printf '::error::adb sees no device; start the emulator or connect the phone, then retry\n' >&2
        else
            printf '::error::adb sees %s devices; disconnect the stale transport\n' "$count" >&2
        fi
        return 1
    fi

    serial=$serials
    ANDROID_SERIAL=$serial
    export ANDROID_SERIAL
    if [ -n "${GITHUB_ENV:-}" ]; then
        printf 'ANDROID_SERIAL=%s\n' "$ANDROID_SERIAL" >>"$GITHUB_ENV"
    fi
    printf 'using adb device %s\n' "$ANDROID_SERIAL"
}
