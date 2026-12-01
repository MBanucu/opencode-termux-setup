#!/usr/bin/env bash
#
# Checks the release re-sign script without a keystore, an APK, or a network.
#
# The real signing path is exercised by the release checklist with the project
# key; this test only proves the script parses, documents its flags, and refuses
# the inputs that must never reach apksigner or gh.

set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)
script=$root/tools/release-sign.sh

bash -n "$script"

if command -v shellcheck >/dev/null 2>&1; then
    shellcheck --severity=error "$script"
fi

help=$("$script" --help)
for expected in --apk --version --keystore --alias --storepass --keypass \
                --expected-fingerprint --force; do
    if ! grep -q -- "$expected" <<<"$help"; then
        printf 'release-sign-test: --help does not mention %s\n' "$expected" >&2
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
        --storepass test --keypass test 2>&1); then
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
        --storepass-file "$inside_pass" --keypass test 2>&1); then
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

printf 'release-sign-test: ok\n'
