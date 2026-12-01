#!/usr/bin/env bash
#
# Checks the release re-sign script without a keystore, an APK, or a network.
#
# The real signing path is exercised by the release checklist with the project
# key; this test proves the script parses, documents its flags, refuses the
# inputs that must never reach apksigner or gh, and selects the release gate
# runs from fixtures with a fake gh on PATH.

set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)
script=$root/tools/release-sign.sh

bash -n "$script"

if command -v shellcheck >/dev/null 2>&1; then
    shellcheck --severity=error "$script"
fi

help=$("$script" --help)
for expected in --apk --version --keystore --alias --storepass --keypass \
                --expected-fingerprint --force --skip-gate; do
    if ! grep -q -- "$expected" <<<"$help"; then
        printf 'release-sign-test: --help does not mention %s\n' "$expected" >&2
        exit 1
    fi
done
for expected in 'android.yml' 'e2e-arm64.yml' 'completed' 'successful'; do
    if ! grep -q -- "$expected" <<<"$help"; then
        printf 'release-sign-test: --help does not describe the default gate (%s)\n' "$expected" >&2
        exit 1
    fi
done

if output=$("$script" 2>&1); then
    printf 'release-sign-test: missing inputs were accepted\n' >&2
    exit 1
fi
case "$output" in
    *"--apk"*) ;;
    *)
        printf 'release-sign-test: missing-input error did not name --apk:\n%s\n' "$output" >&2
        exit 1
        ;;
esac

tmp=$(mktemp -d "${TMPDIR:-/tmp}/release-sign-test.XXXXXX")
inside_keystore=$root/.release-sign-test.keystore
inside_pass=$root/.release-sign-test.pass
cleanup() {
    rm -rf "$tmp"
    rm -f "$inside_keystore" "$inside_pass"
}
trap cleanup EXIT

printf 'not an apk\n' > "$tmp/input.apk"
printf 'not a keystore\n' > "$inside_keystore"

if output=$("$script" --apk "$tmp/input.apk" --version 0.0.0 \
        --keystore "$inside_keystore" --alias test \
        --storepass test --keypass test --skip-gate 2>&1); then
    printf 'release-sign-test: keystore inside the repository was accepted\n' >&2
    exit 1
fi
case "$output" in
    *"inside the repository"*) ;;
    *)
        printf 'release-sign-test: unexpected keystore error:\n%s\n' "$output" >&2
        exit 1
        ;;
esac

printf 'not a keystore\n' > "$tmp/outside.keystore"
printf 'secret\n' > "$inside_pass"

if output=$("$script" --apk "$tmp/input.apk" --version 0.0.0 \
        --keystore "$tmp/outside.keystore" --alias test \
        --storepass-file "$inside_pass" --keypass test --skip-gate 2>&1); then
    printf 'release-sign-test: password file inside the repository was accepted\n' >&2
    exit 1
fi
case "$output" in
    *"inside the repository"*) ;;
    *)
        printf 'release-sign-test: unexpected password-file error:\n%s\n' "$output" >&2
        exit 1
        ;;
esac

# The gate fixtures use a temporary repository and tag, so the real checkout is
# never tagged. The script is copied there so its repository-relative checks use
# the fixture root.
gate_repo=$tmp/gate-repo
mkdir -p "$gate_repo/tools"
cp "$script" "$gate_repo/tools/release-sign.sh"
git init -q --initial-branch=main "$gate_repo"
git -C "$gate_repo" config user.name "release-sign test"
git -C "$gate_repo" config user.email "release-sign@example.invalid"
printf 'gate fixture\n' > "$gate_repo/README"
git -C "$gate_repo" add README tools/release-sign.sh
git -C "$gate_repo" commit -q -m "gate fixture"
git -C "$gate_repo" tag v0.0.0
gate_script=$gate_repo/tools/release-sign.sh
gate_commit=$(git -C "$gate_repo" rev-parse HEAD)

fakebin=$tmp/bin
mkdir -p "$fakebin"
cat > "$fakebin/gh" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
[ "${1:-}" = run ] && [ "${2:-}" = list ] || {
    printf 'fake gh: unexpected command: %s\n' "$*" >&2
    exit 2
}
workflow=''
while [ $# -gt 0 ]; do
    case "$1" in
        --workflow)
            workflow=$2
            shift 2
            ;;
        *)
            shift
            ;;
    esac
done
printf '%s\n' "$workflow" >> "${GH_CALL_LOG:?}"
case "$workflow" in
    android.yml) cat "${GH_FIXTURES:?}/android.runs" ;;
    e2e-arm64.yml) cat "${GH_FIXTURES:?}/e2e.runs" ;;
    *)
        printf 'fake gh: unexpected workflow: %s\n' "$workflow" >&2
        exit 2
        ;;
esac
EOF
chmod +x "$fakebin/gh"

last_output=''
last_status=0

run_sign() {
    local status
    set +e
    last_output=$(PATH="$fakebin:$PATH" \
        GH_CALL_LOG="$fixtures/calls.log" GH_FIXTURES="$fixtures" \
        bash "$gate_script" \
        --apk "$tmp/missing.apk" --version 0.0.0 \
        --keystore "$tmp/outside.keystore" --alias test \
        --storepass test --keypass test --repo example/repo "$@" 2>&1)
    status=$?
    set -e
    last_status=$status
}

expect_status() {
    local expected=$1 label=$2
    if [ "$last_status" -eq "$expected" ]; then
        return 0
    fi
    printf 'release-sign-test: %s: expected exit %s, got %s\n%s\n' \
        "$label" "$expected" "$last_status" "$last_output" >&2
    exit 1
}

expect_contains() {
    local needle=$1 label=$2
    if grep -Fq -- "$needle" <<<"$last_output"; then
        return 0
    fi
    printf 'release-sign-test: %s: output does not contain %s\n%s\n' \
        "$label" "$needle" "$last_output" >&2
    exit 1
}

expect_not_contains() {
    local needle=$1 label=$2
    if grep -Fq -- "$needle" <<<"$last_output"; then
        printf 'release-sign-test: %s: output unexpectedly contains %s\n%s\n' \
            "$label" "$needle" "$last_output" >&2
        exit 1
    fi
}

new_fixtures() {
    local name=$1
    fixtures=$tmp/fixtures-$name
    rm -rf "$fixtures"
    mkdir -p "$fixtures"
    : > "$fixtures/android.runs"
    : > "$fixtures/e2e.runs"
    : > "$fixtures/calls.log"
}

add_run() {
    local file=$1 id=$2 branch=$3 sha=$4 event=$5 status=$6 conclusion=$7 url=$8
    printf '%s\x1f%s\x1f%s\x1f%s\x1f%s\x1f%s\x1f%s\n' \
        "$id" "$branch" "$sha" "$event" "$status" "$conclusion" "$url" \
        >> "$fixtures/$file.runs"
}

# Both tags are green. The newer android run on v is selected by databaseId,
# not by the order the fake gh prints. e2e only looks at the v* tag.
new_fixtures green
add_run android 101 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/101
add_run android 103 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/103
add_run android 102 android-v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/102
add_run e2e 202 android-v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/202
add_run e2e 201 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/201
run_sign
expect_status 1 "green gate continues to the APK check"
expect_contains "gate: android latest run 103 on v0.0.0 is green" \
    "android selects the newest green v run"
expect_contains "gate: android latest run 102 on android-v0.0.0 is green" \
    "android checks the android-v tag run too"
expect_contains "gate: e2e-arm64 latest run 201 on v0.0.0 is green" \
    "e2e selects the v* tag run"
expect_not_contains "gate: e2e-arm64 latest run 202" \
    "e2e does not select the android-v run"
expect_contains "gate: latest android and e2e-arm64 runs are green" \
    "both gates are reported green"
expect_contains "APK not found" "only the missing test APK stops the green path"

new_fixtures red
add_run android 301 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/301
add_run e2e 302 v0.0.0 "$gate_commit" push completed failure \
    https://github.com/example/repo/actions/runs/302
run_sign
expect_status 1 "a red e2e run fails the gate"
expect_contains "https://github.com/example/repo/actions/runs/302" "red gate prints the run URL"
expect_contains "$gate_commit" "red gate prints the commit"
expect_contains "completed/failure" "red gate prints the conclusion"

new_fixtures queued
add_run android 401 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/401
add_run e2e 402 v0.0.0 "$gate_commit" push queued '' \
    https://github.com/example/repo/actions/runs/402
run_sign
expect_status 1 "a queued e2e run fails the gate"
expect_contains "https://github.com/example/repo/actions/runs/402" "queued gate prints the run URL"
expect_contains "queued" "queued gate prints the status"
expect_contains "$gate_commit" "queued gate prints the commit"

new_fixtures cancelled
add_run android 411 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/411
add_run e2e 412 v0.0.0 "$gate_commit" push completed cancelled \
    https://github.com/example/repo/actions/runs/412
run_sign
expect_status 1 "a cancelled e2e run fails the gate"
expect_contains "https://github.com/example/repo/actions/runs/412" "cancelled gate prints the run URL"
expect_contains "completed/cancelled" "cancelled gate prints the conclusion"

new_fixtures missing
add_run android 501 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/501
run_sign
expect_status 1 "a missing e2e run fails the gate"
expect_contains "no e2e-arm64.yml run on v0.0.0 for commit $gate_commit" \
    "missing gate names the workflow, ref and commit"

# A newer red run on the v tag must override an older green run, even when the
# fake gh prints the newer run first.
new_fixtures newer-red-v
add_run android 801 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/801
add_run e2e 803 v0.0.0 "$gate_commit" push completed failure \
    https://github.com/example/repo/actions/runs/803
add_run e2e 802 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/802
run_sign
expect_status 1 "a newer red e2e run fails despite an older green run"
expect_contains "latest e2e-arm64.yml run 803 on v0.0.0 for commit $gate_commit is not green (completed/failure)" \
    "the latest red e2e run is named"
expect_contains "https://github.com/example/repo/actions/runs/803" \
    "the newer red e2e run URL is printed"
expect_not_contains "gate: e2e-arm64 latest run 802 on v0.0.0 is green" \
    "the older green e2e run is not accepted"

# A newer queued run on the release tag must override an older green run. The
# fake gh prints the older run first, so latest selection cannot rely on order.
new_fixtures newer-queued-v
add_run android 901 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/901
add_run android 903 v0.0.0 "$gate_commit" push queued '' \
    https://github.com/example/repo/actions/runs/903
add_run e2e 902 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/902
run_sign
expect_status 1 "a newer queued android run fails despite an older green run"
expect_contains "latest android.yml run 903 on v0.0.0 for commit $gate_commit is not green (queued)" \
    "the latest queued android run is named"
expect_contains "https://github.com/example/repo/actions/runs/903" \
    "the newer queued android run URL is printed"

# The release tag is green, but a newer red run on the android-v tag must still
# fail the gate.
new_fixtures android-v-red
add_run android 1001 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/1001
add_run android 1003 android-v0.0.0 "$gate_commit" push completed failure \
    https://github.com/example/repo/actions/runs/1003
add_run android 1002 android-v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/1002
add_run e2e 1004 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/1004
run_sign
expect_status 1 "a red android-v run fails even when the v run is green"
expect_contains "gate: android latest run 1001 on v0.0.0 is green" \
    "the v run itself is green"
expect_contains "latest android.yml run 1003 on android-v0.0.0 for commit $gate_commit is not green (completed/failure)" \
    "the latest android-v run is named"
expect_contains "https://github.com/example/repo/actions/runs/1003" \
    "the red android-v run URL is printed"

# A tag that was never triggered (for example, paths did not change) has no
# run; the v run alone is enough for android.
new_fixtures android-v-missing
add_run android 1101 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/1101
add_run e2e 1102 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/1102
run_sign
expect_status 1 "missing android-v run continues to the APK check"
expect_contains "gate: android has no run on android-v0.0.0; the v0.0.0 run alone is enough" \
    "missing android-v run is allowed when v is green"
expect_contains "gate: android latest run 1101 on v0.0.0 is green" \
    "the v run still gates android"
expect_contains "APK not found" "the green path still reaches the APK check"

# A green android-v run cannot substitute for a missing v run: the release tag
# itself must have a green latest run.
new_fixtures v-missing
add_run android 1201 android-v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/1201
add_run e2e 1202 v0.0.0 "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/1202
run_sign
expect_status 1 "a missing v run fails even when android-v is green"
expect_contains "no android.yml run on v0.0.0 for commit $gate_commit" \
    "missing v run is named"

new_fixtures wrong-commit
other_commit=0123456789abcdef0123456789abcdef01234567
add_run android 601 v0.0.0 "$other_commit" push completed success \
    https://github.com/example/repo/actions/runs/601
add_run e2e 602 v0.0.0 "$other_commit" push completed success \
    https://github.com/example/repo/actions/runs/602
run_sign
expect_status 1 "a run for another commit fails the gate"
expect_contains "headSha $other_commit != $gate_commit" "wrong commit is named in the error"
expect_contains "$gate_commit" "wrong-commit error prints the expected commit"
expect_contains "https://github.com/example/repo/actions/runs/601" "wrong-commit error prints the run URL"

new_fixtures wrong-ref
add_run android 701 main "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/701
add_run android 702 v0.0.0 "$gate_commit" pull_request completed success \
    https://github.com/example/repo/actions/runs/702
add_run e2e 703 main "$gate_commit" push completed success \
    https://github.com/example/repo/actions/runs/703
run_sign
expect_status 1 "runs for main and a pull request fail the gate"
expect_contains "event pull_request is not a tag push or dispatch" "pull request run is rejected"
expect_contains "ref main is not one of" "main run is rejected"
expect_contains "https://github.com/example/repo/actions/runs/702" "wrong-ref error prints the PR run URL"

new_fixtures skip
run_sign --skip-gate
expect_status 1 "skip-gate continues to the APK check"
expect_contains "release gate bypassed with --skip-gate" "skip-gate prints the emergency warning"
expect_contains "APK not found" "skip-gate does not query the release runs"
if [ -s "$fixtures/calls.log" ]; then
    printf 'release-sign-test: --skip-gate still called gh\n' >&2
    exit 1
fi

# gh is required by default, but --skip-gate must not require it.
minbin=$tmp/minbin
mkdir -p "$minbin"
ln -s "$(command -v dirname)" "$minbin/dirname"
ln -s "$(command -v readlink)" "$minbin/readlink"
set +e
last_output=$(env PATH="$minbin" "$BASH" "$script" \
    --apk "$tmp/missing.apk" --version 0.0.0 \
    --keystore "$tmp/outside.keystore" --alias test \
    --storepass test --keypass test --repo example/repo 2>&1)
last_status=$?
set -e
expect_status 1 "a missing gh fails the default gate"
expect_contains "gh is not on PATH" "missing gh error names gh"

printf 'release-sign-test: ok\n'
