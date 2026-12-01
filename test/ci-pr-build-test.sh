#!/usr/bin/env bash
#
# Checks that pull requests compile the app.
#
#   bash test/ci-pr-build-test.sh
#
# `build debug apk` is this repository's only compiler. It has to run on every
# pull request and must not be skipped by an `if:` or hidden behind a `paths:`
# filter: a skipped required check either blocks the PR or reports no check at
# all. The release, Termux and e2e builds stay off pull requests.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
workflow=$root/.github/workflows/android.yml

failures=0
pass() { printf '  ok    %s\n' "$1"; }
fail() {
    printf '  FAIL  %s\n' "$1"
    failures=$((failures + 1))
}

# Prints a trigger or job block: the start line plus every following line that
# is indented deeper. This is a block extractor, not a YAML parser.
block() {
    awk -v start="$2" '
        function indent(line) { match(line, /^ */); return RLENGTH }
        inside && $0 !~ /^[[:space:]]*$/ && indent($0) <= base { exit }
        $0 == start && !inside { inside = 1; base = indent($0) }
        inside { print }
    ' "$1"
}

echo "pull requests trigger the workflow without a path filter"
trigger=$(block "$workflow" '  pull_request:')
if [ -n "$trigger" ]; then
    pass "pull_request is configured"
else
    fail "android.yml has no pull_request trigger"
fi
if printf '%s\n' "$trigger" | grep -qE '^[[:space:]]+paths:'; then
    fail "pull_request has a paths: filter; a docs-only PR would report none of the required checks"
else
    pass "pull_request has no paths: filter"
fi

echo "the debug build runs on pull requests"
job=$(block "$workflow" '  build:')
if printf '%s\n' "$job" | grep -qx '    name: build debug apk'; then
    pass "the build job is named 'build debug apk'"
else
    fail "the build job no longer has the required-check name 'build debug apk'"
fi
if printf '%s\n' "$job" | grep -qx '    needs: metadata'; then
    pass "the build job still needs metadata"
else
    fail "the build job no longer needs metadata"
fi
if printf '%s\n' "$job" | grep -qE '^[[:space:]]+if:'; then
    fail "the build job has an if:; a skipped required check does not compile the PR"
else
    pass "the build job has no if:"
fi

echo "the release gates stay off pull requests"
for name in reproducible termux; do
    gate=$(block "$workflow" "  $name:")
    if printf '%s\n' "$gate" | grep -q "github.event_name != 'pull_request'"; then
        pass "$name stays off pull requests"
    else
        fail "$name would run on pull requests; it is a release gate"
    fi
done
for name in emulator-ui e2e-arm64; do
    file=$root/.github/workflows/$name.yml
    if grep -qE '^[[:space:]]*pull_request:' "$file"; then
        fail "$name.yml triggers on pull_request; e2e is a release gate"
    else
        pass "$name.yml does not trigger on pull_request"
    fi
done

echo
if [ "$failures" -eq 0 ]; then
    echo "PR build gate checks passed"
else
    echo "$failures PR build gate check(s) failed"
fi
exit $((failures > 0))
