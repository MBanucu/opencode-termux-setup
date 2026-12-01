#!/usr/bin/env bash
#
# Re-signs a CI-built APK with the project release key and verifies it.
#
# The release keystore is deliberately not in this repository. Pass its path,
# the alias and the passwords through flags or the environment; the script
# copies the APK to a temporary directory, strips the CI signature, signs with
# apksigner, checks the signer SHA-256, and prints the exact gh command.
#
# Run with --help for the full flag list.

set -euo pipefail
umask 077

# The project key that signed 0.3.0, 0.4.0 and 0.4.1. This is the single source
# of truth for the expected signer; docs/release.md points here. Override only
# when the key is rotated, with --expected-fingerprint or EXPECTED_FINGERPRINT.
readonly default_fingerprint='20:17:19:fd:52:88:d5:c4:d4:95:be:08:6a:86:cf:9e:a7:de:ee:b1:04:da:46:45:93:8a:4a:12:f1:9d:b3:e6'
readonly default_repo='MBanucu/opencode-termux-setup'

script_path=${BASH_SOURCE[0]}
if command -v readlink >/dev/null 2>&1; then
    resolved_script=$(readlink -f "$script_path" 2>/dev/null || true)
    if [ -n "$resolved_script" ]; then
        script_path=$resolved_script
    fi
fi
root=$(cd "$(dirname "$script_path")/.." && pwd -P)

tmpdir=''
cleanup() {
    if [ -n "$tmpdir" ] && [ -d "$tmpdir" ]; then
        rm -rf "$tmpdir"
    fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

die() {
    printf 'release-sign: %s\n' "$*" >&2
    exit 1
}

warn() {
    printf 'release-sign: warning: %s\n' "$*" >&2
}

usage() {
    cat <<'EOF'
Usage: tools/release-sign.sh --apk PATH --version X.Y.Z --keystore PATH --alias NAME

Re-sign a CI-built APK with the project release key and verify the result.

Required (flags or environment):
  --apk PATH                  CI-built APK (debug or unsigned)
  --version X.Y.Z             release version; tag defaults to vX.Y.Z
  --keystore PATH             keystore outside this repository
  --alias NAME                key alias
  --storepass PASS            keystore password (KEYSTORE_PASSWORD)
  --keypass PASS              key password (KEY_PASSWORD; defaults to storepass)
  --storepass-file PATH       read the keystore password from PATH
  --keypass-file PATH         read the key password from PATH

Optional:
  --expected-fingerprint FP   signer SHA-256; default is the project key
  --out PATH                  signed APK; default ./opencode-termux-setup-X.Y.Z.apk
  --tag TAG                   release tag; default vX.Y.Z
  --repo OWNER/REPO           GitHub repository; default MBanucu/opencode-termux-setup
  --apksigner PATH            apksigner binary; default PATH or the Android SDK
  --force                     overwrite an existing output and release asset
  --skip-gate                 emergency only: skip the tag's CI run check
  -h, --help                  show this help

Environment: APK, VERSION, KEYSTORE, KEY_ALIAS, KEYSTORE_PASSWORD,
KEY_PASSWORD, KEYSTORE_PASSWORD_FILE, KEY_PASSWORD_FILE,
EXPECTED_FINGERPRINT, OUT, TAG, GH_REPO, APKSIGNER.

Before signing, the script resolves the tag to a commit and requires the latest
android.yml and e2e-arm64.yml runs for that commit to be completed successful.
For android, the latest android-vX.Y.Z run is checked too when that tag has one;
a missing android-v run is allowed, but e2e only counts the v* tag. A newer
queued, failed, cancelled or missing run stops it and prints the run URLs.
--skip-gate bypasses that check; use it only in an emergency and record it in
the release notes.

The script refuses a keystore or password file inside the repository, fails if
the signer fingerprint does not match, and prints the exact gh release command.
It never uploads or publishes anything itself.
EOF
    printf '\nExpected signer SHA-256 (default): %s\n' "$default_fingerprint"
}

apk=${APK:-}
version=${VERSION:-}
keystore=${KEYSTORE:-}
key_alias=${KEY_ALIAS:-}
storepass=${KEYSTORE_PASSWORD:-}
keypass=${KEY_PASSWORD:-}
storepass_file=${KEYSTORE_PASSWORD_FILE:-}
keypass_file=${KEY_PASSWORD_FILE:-}
expected_fingerprint=${EXPECTED_FINGERPRINT:-$default_fingerprint}
out=${OUT:-}
tag=${TAG:-}
repo=${GH_REPO:-$default_repo}
apksigner=${APKSIGNER:-}
force=0
skip_gate=0

while [ $# -gt 0 ]; do
    case "$1" in
        --apk)
            [ $# -ge 2 ] || die "--apk needs a value"
            apk=$2
            shift 2
            ;;
        --version)
            [ $# -ge 2 ] || die "--version needs a value"
            version=$2
            shift 2
            ;;
        --keystore)
            [ $# -ge 2 ] || die "--keystore needs a value"
            keystore=$2
            shift 2
            ;;
        --alias)
            [ $# -ge 2 ] || die "--alias needs a value"
            key_alias=$2
            shift 2
            ;;
        --storepass)
            [ $# -ge 2 ] || die "--storepass needs a value"
            storepass=$2
            shift 2
            ;;
        --keypass)
            [ $# -ge 2 ] || die "--keypass needs a value"
            keypass=$2
            shift 2
            ;;
        --storepass-file)
            [ $# -ge 2 ] || die "--storepass-file needs a value"
            storepass_file=$2
            shift 2
            ;;
        --keypass-file)
            [ $# -ge 2 ] || die "--keypass-file needs a value"
            keypass_file=$2
            shift 2
            ;;
        --expected-fingerprint)
            [ $# -ge 2 ] || die "--expected-fingerprint needs a value"
            expected_fingerprint=$2
            shift 2
            ;;
        --out)
            [ $# -ge 2 ] || die "--out needs a value"
            out=$2
            shift 2
            ;;
        --tag)
            [ $# -ge 2 ] || die "--tag needs a value"
            tag=$2
            shift 2
            ;;
        --repo)
            [ $# -ge 2 ] || die "--repo needs a value"
            repo=$2
            shift 2
            ;;
        --apksigner)
            [ $# -ge 2 ] || die "--apksigner needs a value"
            apksigner=$2
            shift 2
            ;;
        --force)
            force=1
            shift
            ;;
        --skip-gate)
            skip_gate=1
            shift
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            die "unknown argument: $1 (try --help)"
            ;;
    esac
done

[ -n "$apk" ] || die "missing --apk (or APK)"
[ -n "$version" ] || die "missing --version (or VERSION)"
[ -n "$keystore" ] || die "missing --keystore (or KEYSTORE)"
[ -n "$key_alias" ] || die "missing --alias (or KEY_ALIAS)"
[ -n "$repo" ] || die "missing --repo (or GH_REPO)"

version=${version#v}
[[ $version =~ ^[0-9A-Za-z][0-9A-Za-z._-]*$ ]] || die "invalid version: $version"
if [ -z "$tag" ]; then
    tag="v$version"
fi

resolve_path() {
    local path=$1
    if command -v realpath >/dev/null 2>&1; then
        realpath "$path"
    else
        local dir
        dir=$(cd "$(dirname "$path")" && pwd -P) || return 1
        printf '%s/%s\n' "${dir%/}" "$(basename "$path")"
    fi
}

resolve_output_path() {
    local path=$1
    local dir
    local base
    dir=$(dirname "$path")
    base=$(basename "$path")
    dir=$(cd "$dir" && pwd -P) || return 1
    printf '%s/%s\n' "${dir%/}" "$base"
}

require_outside_repo() {
    local path=$1
    local label=$2
    local real
    real=$(resolve_path "$path") || die "cannot resolve $label: $path"
    case "$real" in
        "$root"|"$root"/*)
            die "$label is inside the repository: $real; keep it outside $root"
            ;;
    esac
    printf '%s\n' "$real"
}

read_password_file() {
    local file=$1
    local value=''
    [ -f "$file" ] || die "password file not found: $file"
    [ -r "$file" ] || die "password file is not readable: $file"
    IFS= read -r value < "$file" || true
    [ -n "$value" ] || die "password file is empty: $file"
    printf '%s' "$value"
}

find_apksigner() {
    local sdk
    local candidate
    if [ -n "$apksigner" ]; then
        [ -x "$apksigner" ] || die "apksigner is not executable: $apksigner"
        printf '%s\n' "$apksigner"
        return 0
    fi
    if command -v apksigner >/dev/null 2>&1; then
        command -v apksigner
        return 0
    fi
    for sdk in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "${HOME:-}/android-sdk"; do
        [ -n "$sdk" ] || continue
        [ -d "$sdk/build-tools" ] || continue
        candidate=$(find "$sdk/build-tools" -maxdepth 2 -type f -name apksigner 2>/dev/null | sort -V | tail -n 1)
        if [ -n "$candidate" ] && [ -x "$candidate" ]; then
            printf '%s\n' "$candidate"
            return 0
        fi
    done
    die "apksigner not found; set APKSIGNER or install Android build-tools"
}

sha256_of() {
    local file=$1
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$file" | awk '{print $1}'
    elif command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "$file" | awk '{print $1}'
    else
        die "sha256sum or shasum is required"
    fi
}

format_fingerprint() {
    printf '%s' "$1" | sed 's/../&:/g; s/:$//'
}

print_create_cmd() {
    printf 'gh release create %q %q --repo %q --title %q --generate-notes\n' \
        "$tag" "$out#$asset_name" "$repo" "$tag"
}

print_upload_cmd() {
    printf 'gh release upload %q %q --repo %q' \
        "$tag" "$out#$asset_name" "$repo"
    if [ "$force" -eq 1 ]; then
        printf ' --clobber'
    fi
    printf '\n'
}

gate_query_runs() {
    local workflow=$1
    local commit=$2
    gh run list --repo "$repo" --workflow "$workflow" \
        --commit "$commit" --limit 1000 \
        --json databaseId,headBranch,headSha,event,status,conclusion,url \
        --jq '.[] | [(.databaseId|tostring), (.headBranch // ""), (.headSha // ""), (.event // ""), (.status // ""), (.conclusion // ""), (.url // "")] | join("\u001f")'
}

gate_check_workflow() {
    local workflow=$1
    local label=$2
    local commit=$3
    local required_ref=$4
    local optional_ref=${5:-}
    local runs
    local id branch sha event status conclusion url
    local i r wanted latest_id latest_index allowed_ref observed detail note
    local failed=0
    local missing_required=0
    local -a refs=("$required_ref")
    local -a is_required=(1)
    local -a run_id=()
    local -a run_branch=()
    local -a run_sha=()
    local -a run_event=()
    local -a run_status=()
    local -a run_conclusion=()
    local -a run_url=()

    if [ -n "$optional_ref" ] && [ "$optional_ref" != "$required_ref" ]; then
        refs+=("$optional_ref")
        is_required+=(0)
    fi

    if ! runs=$(gate_query_runs "$workflow" "$commit"); then
        die "could not query $workflow runs for $repo at commit $commit; run 'gh auth status' and retry"
    fi

    while IFS=$'\x1f' read -r id branch sha event status conclusion url; do
        [ -n "$id" ] || continue
        run_id+=("$id")
        run_branch+=("$branch")
        run_sha+=("$sha")
        run_event+=("$event")
        run_status+=("$status")
        run_conclusion+=("$conclusion")
        run_url+=("$url")
    done <<< "$runs"

    for r in "${!refs[@]}"; do
        wanted=${refs[$r]}
        latest_id=''
        latest_index=-1
        for i in "${!run_id[@]}"; do
            [ "${run_branch[$i]}" = "$wanted" ] || continue
            case "${run_event[$i]}" in
                push|release|workflow_dispatch) ;;
                *) continue ;;
            esac
            [ "${run_sha[$i],,}" = "${commit,,}" ] || continue
            if [ -z "$latest_id" ] || [ "${run_id[$i]}" -gt "$latest_id" ]; then
                latest_id=${run_id[$i]}
                latest_index=$i
            fi
        done

        if [ "$latest_index" -lt 0 ]; then
            if [ "${is_required[$r]}" -eq 1 ]; then
                printf 'release-sign: release gate: no %s run on %s for commit %s\n' \
                    "$workflow" "$wanted" "$commit" >&2
                missing_required=1
                failed=1
            else
                printf 'gate: %s has no run on %s; the %s run alone is enough\n' \
                    "$label" "$wanted" "$required_ref"
            fi
            continue
        fi

        detail="${run_status[$latest_index]}"
        [ -z "${run_conclusion[$latest_index]}" ] || detail="$detail/${run_conclusion[$latest_index]}"
        if [ "${run_status[$latest_index]}" = completed ] && \
                [ "${run_conclusion[$latest_index]}" = success ]; then
            printf 'gate: %s latest run %s on %s is green: %s\n' \
                "$label" "${run_id[$latest_index]}" "$wanted" "${run_url[$latest_index]}"
        else
            printf 'release-sign: release gate: latest %s run %s on %s for commit %s is not green (%s): %s\n' \
                "$workflow" "${run_id[$latest_index]}" "$wanted" "$commit" "$detail" \
                "${run_url[$latest_index]}" >&2
            failed=1
        fi
    done

    if [ "$missing_required" -eq 1 ] && [ "${#run_id[@]}" -gt 0 ]; then
        observed=0
        for i in "${!run_id[@]}"; do
            detail="${run_status[$i]}"
            [ -z "${run_conclusion[$i]}" ] || detail="$detail/${run_conclusion[$i]}"
            note=''
            if [ "${run_sha[$i],,}" != "${commit,,}" ]; then
                note="; headSha ${run_sha[$i]} != $commit"
            else
                case "${run_event[$i]}" in
                    push|release|workflow_dispatch) ;;
                    *) note="; event ${run_event[$i]} is not a tag push or dispatch" ;;
                esac
                if [ -z "$note" ]; then
                    allowed_ref=0
                    for wanted in "${refs[@]}"; do
                        if [ "${run_branch[$i]}" = "$wanted" ]; then
                            allowed_ref=1
                            break
                        fi
                    done
                    [ "$allowed_ref" -eq 1 ] || note="; ref ${run_branch[$i]} is not one of: ${refs[*]}"
                fi
            fi
            [ -n "$note" ] || continue
            if [ "$observed" -eq 0 ]; then
                printf '  runs not counted for %s:\n' "$workflow" >&2
                observed=1
            fi
            printf '  %s [%s %s %s]%s\n' \
                "${run_url[$i]}" "${run_branch[$i]}" "${run_event[$i]}" "$detail" "$note" >&2
        done
    fi
    return "$failed"
}

check_release_gate() {
    command -v gh >/dev/null 2>&1 || \
        die "gh is not on PATH; the release gate needs gh (or --skip-gate only for an emergency)"
    command -v git >/dev/null 2>&1 || die "git is not on PATH; cannot resolve tag $tag"

    local commit
    commit=$(git -C "$root" rev-parse --verify --quiet "refs/tags/${tag}^{commit}") || \
        die "cannot resolve tag $tag in $root; fetch tags or pass --tag"
    local release_tag=$tag
    case "$tag" in
        android-v*) release_tag=${tag#android-} ;;
    esac
    local android_tag="android-$release_tag"

    local failed=0
    gate_check_workflow android.yml android "$commit" "$release_tag" "$android_tag" || failed=1
    gate_check_workflow e2e-arm64.yml e2e-arm64 "$commit" "$release_tag" || failed=1
    if [ "$failed" -ne 0 ]; then
        die "release gate failed for commit $commit (tag $tag); wait for the latest android and e2e runs to be green, or pass --skip-gate only for an emergency"
    fi
    printf 'gate: latest android and e2e-arm64 runs are green for %s at %s\n' "$tag" "$commit"
}

if [ "$skip_gate" -eq 1 ]; then
    warn "release gate bypassed with --skip-gate; record the bypass and the tested tag/commit in the release notes"
else
    check_release_gate
fi

[ -f "$keystore" ] || die "keystore not found: $keystore"
[ -r "$keystore" ] || die "keystore is not readable: $keystore"
keystore_real=$(require_outside_repo "$keystore" "keystore") || exit 1

if [ -n "$storepass" ] && [ -n "$storepass_file" ]; then
    die "give --storepass or --storepass-file, not both"
fi
if [ -n "$keypass" ] && [ -n "$keypass_file" ]; then
    die "give --keypass or --keypass-file, not both"
fi
if [ -n "$storepass_file" ]; then
    [ -f "$storepass_file" ] || die "store password file not found: $storepass_file"
    storepass_file_real=$(require_outside_repo "$storepass_file" "store password file") || exit 1
    storepass=$(read_password_file "$storepass_file_real") || exit 1
fi
[ -n "$storepass" ] || die "missing keystore password: use --storepass, --storepass-file, or KEYSTORE_PASSWORD"
if [ -n "$keypass_file" ]; then
    [ -f "$keypass_file" ] || die "key password file not found: $keypass_file"
    keypass_file_real=$(require_outside_repo "$keypass_file" "key password file") || exit 1
    keypass=$(read_password_file "$keypass_file_real") || exit 1
fi
if [ -z "$keypass" ]; then
    keypass=$storepass
fi
[ -n "$keypass" ] || die "missing key password: use --keypass, --keypass-file, or KEY_PASSWORD"
case "$storepass" in
    *$'\n'*) die "keystore password must not contain a newline" ;;
esac
case "$keypass" in
    *$'\n'*) die "key password must not contain a newline" ;;
esac

[ -f "$apk" ] || die "APK not found: $apk"
[ -r "$apk" ] || die "APK is not readable: $apk"
apk_real=$(resolve_path "$apk") || die "cannot resolve APK: $apk"
apk_bytes=$(wc -c < "$apk_real" | tr -d '[:space:]')
[ "$apk_bytes" -gt 0 ] || die "APK is empty: $apk"

asset_name="opencode-termux-setup-$version.apk"
if [ -z "$out" ]; then
    out="./$asset_name"
fi
if [ -d "$out" ]; then
    die "output is a directory: $out"
fi
if [ -e "$out" ] && [ "$force" -ne 1 ]; then
    die "output already exists: $out (pass --force to overwrite)"
fi
out_dir=$(dirname "$out")
mkdir -p "$out_dir" || die "cannot create output directory: $out_dir"
out_real=$(resolve_output_path "$out") || die "cannot resolve output path: $out"
if [ "$out_real" = "$apk_real" ]; then
    die "output must differ from the input APK: $out"
fi
if [ "$out_real" = "$keystore_real" ]; then
    die "output must not overwrite the keystore: $out"
fi
case "$out_real" in
    "$root"/*)
        warn "output is inside the repository; do not commit it"
        ;;
esac
out=$out_real

tmpdir=$(mktemp -d "${TMPDIR:-/tmp}/release-sign.XXXXXX") || die "cannot create a temporary directory"
chmod 700 "$tmpdir"
tmpdir_real=$(resolve_path "$tmpdir") || die "cannot resolve temporary directory: $tmpdir"
case "$tmpdir_real" in
    "$root"|"$root"/*)
        rm -rf "$tmpdir"
        tmpdir=''
        die "temporary directory is inside the repository: $tmpdir_real; point TMPDIR outside the checkout"
        ;;
esac

apksigner_bin=$(find_apksigner) || exit 1
command -v zip >/dev/null 2>&1 || die "zip is not on PATH; install zip"

remote_state=unknown
existing_assets=''
if command -v gh >/dev/null 2>&1; then
    gh_err=$tmpdir/gh.err
    if existing_assets=$(gh release view "$tag" --repo "$repo" --json assets --jq '.assets[].name' 2>"$gh_err"); then
        remote_state=exists
        if printf '%s\n' "$existing_assets" | grep -Fxq "$asset_name"; then
            if [ "$force" -ne 1 ]; then
                die "release $tag already has $asset_name; pass --force to overwrite it"
            fi
            remote_state=asset-exists
        fi
    elif grep -qi 'release not found' "$gh_err"; then
        remote_state=absent
    else
        cat "$gh_err" >&2
        die "could not query release $tag in $repo; run 'gh auth status' and retry"
    fi
else
    warn "gh is not on PATH; the existing release asset was not checked"
fi

unsigned=$tmpdir/unsigned.apk
cp "$apk_real" "$unsigned" || die "could not copy the APK"
chmod u+w "$unsigned"
strip_log=$tmpdir/strip.log
if zip -d "$unsigned" 'META-INF/*' >"$strip_log" 2>&1; then
    stripped=$(grep -c '^deleting:' "$strip_log" || true)
    if [ "$stripped" = 1 ]; then
        entry_word=entry
    else
        entry_word=entries
    fi
    printf 'stripped %s META-INF %s from the input APK\n' "$stripped" "$entry_word"
else
    if grep -qi 'Nothing to do' "$strip_log"; then
        warn "the input APK has no META-INF entries to strip"
    else
        cat "$strip_log" >&2
        die "could not strip META-INF from the input APK"
    fi
fi

storepass_tmp=$tmpdir/storepass
keypass_tmp=$tmpdir/keypass
printf '%s\n' "$storepass" > "$storepass_tmp"
printf '%s\n' "$keypass" > "$keypass_tmp"
chmod 600 "$storepass_tmp" "$keypass_tmp"

signed=$tmpdir/signed.apk
sign_log=$tmpdir/sign.log
if ! "$apksigner_bin" sign \
        --ks "$keystore_real" \
        --ks-key-alias "$key_alias" \
        --ks-pass "file:$storepass_tmp" \
        --key-pass "file:$keypass_tmp" \
        --out "$signed" \
        "$unsigned" >"$sign_log" 2>&1; then
    cat "$sign_log" >&2
    die "apksigner sign failed"
fi
if [ -s "$sign_log" ]; then
    cat "$sign_log" >&2
fi

verify_log=$tmpdir/verify.log
if ! "$apksigner_bin" verify --verbose --print-certs "$signed" >"$verify_log" 2>&1; then
    cat "$verify_log" >&2
    die "apksigner verify failed; the signed APK is not valid"
fi

signer_fingerprints=$(sed -n 's/^Signer #[0-9][0-9]* certificate SHA-256 digest: //p' "$verify_log" | tr -d '[:space:]:' | tr 'A-F' 'a-f')
signer_count=$(printf '%s\n' "$signer_fingerprints" | sed '/^$/d' | wc -l | tr -d '[:space:]')
[ "$signer_count" = 1 ] || die "expected exactly one signer, found $signer_count"
signer_fingerprint=$signer_fingerprints
expected_normalized=$(printf '%s' "$expected_fingerprint" | tr -d '[:space:]:' | tr 'A-F' 'a-f')
[[ $expected_normalized =~ ^[0-9a-f]{64}$ ]] || die "expected fingerprint is not a SHA-256: $expected_fingerprint"
if [ "$signer_fingerprint" != "$expected_normalized" ]; then
    die "signer SHA-256 mismatch: got $(format_fingerprint "$signer_fingerprint"), expected $(format_fingerprint "$expected_normalized")"
fi

if [ -e "$out" ] && [ "$force" -ne 1 ]; then
    die "output already exists: $out (pass --force to overwrite)"
fi
mv -f "$signed" "$out" || die "could not write $out"
chmod 644 "$out"

apk_sha256=$(sha256_of "$out") || exit 1
apk_bytes=$(wc -c < "$out" | tr -d '[:space:]')
apk_kib=$(awk -v bytes="$apk_bytes" 'BEGIN { printf "%.1f", bytes / 1024 }')

printf '\n'
printf 'signed APK: %s\n' "$out"
printf 'version:    %s\n' "$version"
printf 'tag:        %s\n' "$tag"
printf 'signer:     %s\n' "$(format_fingerprint "$signer_fingerprint")"
printf 'sha256:     %s\n' "$apk_sha256"
printf 'size:       %s bytes (%s KiB)\n' "$apk_bytes" "$apk_kib"
printf '\n'

case "$remote_state" in
    absent)
        printf 'Next, create the release:\n\n'
        printf '  '
        print_create_cmd
        printf '\nIf the release already exists, upload to it instead:\n\n'
        printf '  '
        print_upload_cmd
        ;;
    exists|asset-exists)
        printf 'Next, upload the asset to the existing release:\n\n'
        printf '  '
        print_upload_cmd
        ;;
    *)
        printf 'Next, publish it (the release state could not be checked):\n\n'
        printf '  # No release yet:\n  '
        print_create_cmd
        printf '\n  # Release already exists:\n  '
        print_upload_cmd
        ;;
esac

printf '\nThe script did not upload anything. Verify the published asset before announcing it.\n'
