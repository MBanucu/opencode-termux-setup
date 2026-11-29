#!/usr/bin/env bash
#
# Checks that test timings stay a pinned dependency.
#
#   bash test/timings-pin-test.sh
#
# The tool behind the ETA, history and steps output used to be a copy of
# test-timings under test/timings.py, which drifted from the published project.
# This check fails when that copy (or any other vendored timing
# implementation) comes back,
# when the pin in test/requirements.txt moves without this expectation, when the
# e2e script stops calling the console script, or when a workflow that runs the
# e2e suite forgets to install test/requirements.txt.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
expected=0.2.0
requirements=$root/test/requirements.txt

failures=0
pass() { printf '  ok    %s\n' "$1"; }
fail() {
    printf '  FAIL  %s\n' "$1"
    failures=$((failures + 1))
}

echo "test-timings is pinned exactly once"
pins=$(grep -c '^test-timings' "$requirements" 2>/dev/null || true)
if [ "$pins" -ne 1 ]; then
    fail "$requirements has $pins test-timings line(s), expected 1"
elif ! grep -qx "test-timings==$expected" "$requirements"; then
    fail "expected test-timings==$expected, got: $(grep '^test-timings' "$requirements")"
else
    pass "test-timings==$expected"
fi

echo "no vendored timing code remains"
if [ -e "$root/test/timings.py" ]; then
    fail "test/timings.py is back; use the test-timings console script"
else
    pass "test/timings.py is absent"
fi
vendored=$(cd "$root" && git grep -l \
    -e 'CREATE TABLE IF NOT EXISTS timings' -e 'def report_eta' -- test 2>/dev/null \
    | grep -vx 'test/timings-pin-test.sh' || true)
if [ -n "$vendored" ]; then
    fail "vendored timing implementation in: $vendored"
else
    pass "no tracked file under test/ implements timings"
fi

echo "the e2e script calls the installed console script"
if (cd "$root" && git grep -n -e 'timings\.py' -- test 2>/dev/null \
        | grep -v '^test/timings-pin-test.sh:'); then
    fail "a tracked file still names test/timings.py"
else
    pass "nothing names test/timings.py"
fi
if grep -q 'test-timings' "$root/test/android-e2e.sh"; then
    pass "android-e2e.sh resolves test-timings"
else
    fail "android-e2e.sh no longer runs the test-timings console script"
fi

echo "the workflows that run the e2e suite install the requirements"
for workflow in emulator-ui.yml e2e-arm64.yml; do
    file=$root/.github/workflows/$workflow
    if grep -q -- '-r test/requirements.txt' "$file"; then
        pass "$workflow installs test/requirements.txt"
    else
        fail "$workflow runs the e2e suite but does not install test/requirements.txt"
    fi
done

# A cached install is optional, so this is checked only when the venv exists -
# for example after the workflow's install step. It catches a stale venv that
# still has the previous pin.
installed=$root/test/.venv/bin/test-timings
if [ -x "$installed" ]; then
    echo "the installed console script matches the pin"
    got=$("$installed" --version)
    if [ "$got" = "test-timings $expected" ]; then
        pass "$installed reports $got"
    else
        fail "$installed reports '$got', expected 'test-timings $expected'"
    fi
fi

echo
if [ "$failures" -eq 0 ]; then
    echo "timings pin checks passed"
else
    echo "$failures timings pin check(s) failed"
fi
exit $((failures > 0))
