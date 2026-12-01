#!/usr/bin/env bash
#
# Fails if the app starts building Termux's RUN_COMMAND intent by hand again.
#
#   bash test/termux-intent-test.sh
#
# The intent shape lives in io.github.mbanucu:termux-run-command; this app owns
# only the wrapper the intent runs. A literal action, service name or
# RUN_COMMAND_* extra under android/app/src/main means a second copy of that
# contract came back, and the two can drift apart silently. The app's own
# result action (io.github.mbanucu.opencodesetup.RUN_COMMAND_RESULT) is the one
# RUN_COMMAND_* string that is not Termux's and is allowed.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
src="$root/android/app/src/main"

if [ ! -d "$src" ]; then
    echo "missing $src" >&2
    exit 1
fi

# Termux's action, its service, or any of its extra keys. RUN_COMMAND_* is
# matched unanchored so a locally named constant counts too; the app's own
# result action is filtered out by name.
allow='io\.github\.mbanucu\.opencodesetup\.RUN_COMMAND_RESULT'
hits=$(grep -rInE \
    'com\.termux\.RUN_COMMAND|com\.termux\.app\.RunCommandService|RUN_COMMAND_[A-Z_]' \
    "$src" | grep -vE "$allow" || true)

if [ -n "$hits" ]; then
    echo "Termux's RUN_COMMAND contract is re-typed under android/app/src/main:" >&2
    printf '%s\n' "$hits" >&2
    echo >&2
    echo "Build the intent with io.github.mbanucu.termux.TermuxCommand and read" >&2
    echo "its result with io.github.mbanucu.termux.TermuxResult instead." >&2
    exit 1
fi

echo "ok    no RUN_COMMAND action, service or extra key under android/app/src/main"
