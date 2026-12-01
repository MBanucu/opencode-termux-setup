#!/usr/bin/env bash
#
# Checks tools/check-fdroid-commit.sh with temporary git repositories and
# recipe fixtures.
#
#   bash test/fdroid-commit-guard-test.sh
#
# No network and no live remote: origin/main is a local ref.  The repositories
# model the release flow: a release-branch commit is squashed onto main, the tag
# lands on the squash commit, and the recipe still names the branch commit.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
guard=$root/tools/check-fdroid-commit.sh
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

failures=0
last_output=
last_status=0

pass() { printf '  ok    %s\n' "$1"; }
fail() {
    printf '  FAIL  %s\n' "$1"
    failures=$((failures + 1))
}

run_guard() {
    local status
    set +e
    last_output=$(bash "$guard" "$@" 2>&1)
    status=$?
    set -e
    last_status=$status
}

expect_status() {
    local expected=$1 label=$2
    if [ "$last_status" -eq "$expected" ]; then
        pass "$label (exit $last_status)"
    else
        fail "$label: expected exit $expected, got $last_status"
        printf '%s\n' "$last_output" | sed 's/^/    /'
    fi
}

expect_contains() {
    local needle=$1 label=$2
    if printf '%s\n' "$last_output" | grep -Fq -- "$needle"; then
        pass "$label"
    else
        fail "$label: output does not contain '$needle'"
        printf '%s\n' "$last_output" | sed 's/^/    /'
    fi
}

expect_not_contains() {
    local needle=$1 label=$2
    if printf '%s\n' "$last_output" | grep -Fq -- "$needle"; then
        fail "$label: output unexpectedly contains '$needle'"
        printf '%s\n' "$last_output" | sed 's/^/    /'
    else
        pass "$label"
    fi
}

expect_file_contains() {
    local path=$1 needle=$2 label=$3
    if grep -Fq -- "$needle" "$path"; then
        pass "$label"
    else
        fail "$label: $path does not contain '$needle'"
    fi
}

expect_file_not_contains() {
    local path=$1 needle=$2 label=$3
    if grep -Fq -- "$needle" "$path"; then
        fail "$label: $path unexpectedly contains '$needle'"
    else
        pass "$label"
    fi
}

# make_repo <dir> <version>
#
# Creates a repository whose main is the squash commit and whose tag is on that
# squash commit.  The release-branch commit is left dangling, like the deleted
# branch in the real release flow.
make_repo() {
    local dir=$1 version=$2
    local base release squash tree

    git init -q --initial-branch=main "$dir"
    git -C "$dir" config user.name "F-Droid guard test"
    git -C "$dir" config user.email "guard@example.invalid"

    printf 'base\n' > "$dir/base.txt"
    git -C "$dir" add base.txt
    git -C "$dir" commit -q -m "base"
    base=$(git -C "$dir" rev-parse HEAD)

    git -C "$dir" switch -q -c release
    printf 'release %s\n' "$version" > "$dir/app.txt"
    git -C "$dir" add app.txt
    git -C "$dir" commit -q -m "release $version"
    release=$(git -C "$dir" rev-parse HEAD)

    tree=$(git -C "$dir" rev-parse "$release^{tree}")
    git -C "$dir" switch -q main
    squash=$(git -C "$dir" commit-tree "$tree" -p "$base" -m "squash release $version")
    git -C "$dir" reset -q --hard "$squash"
    git -C "$dir" branch -D release >/dev/null
    git -C "$dir" update-ref refs/remotes/origin/main "$squash"
    git -C "$dir" tag "android-v$version" "$squash"

    repo=$dir
    release_commit=$release
    squash_commit=$squash
}

# write_recipe <path> <version> <commit> [<version> <commit> ...]
write_recipe() {
    local path=$1
    local version commit
    shift

    {
        printf 'Builds:\n'
        printf '  # a comment before the first entry\n'
        while [ "$#" -gt 0 ]; do
            version=$1
            commit=$2
            shift 2
            printf '  - versionName: %s\n' "$version"
            printf '    versionCode: 99\n'
            printf '    commit: %s\n' "$commit"
            printf '    subdir: android\n'
            printf '    gradle:\n'
            printf '      - yes\n'
            printf '    prebuild:\n'
            printf "      - sdkmanager 'platforms;android-35'\n"
        done
    } > "$path"
}

echo "unreachable commit"
make_repo "$tmp/repo-unreachable" 1.0.0
recipe=$tmp/recipe-unreachable.yml
write_recipe "$recipe" 1.0.0 "$release_commit"
run_guard --repo "$repo" --recipe "$recipe" --ref origin/main
expect_status 1 "a dangling release commit fails the check"
expect_contains "FAIL  1.0.0 $release_commit" "prints the offending version and full hash"
expect_contains "not reachable from origin/main" "names the ref that does not contain it"

echo "reachable commit"
write_recipe "$recipe" 1.0.0 "$squash_commit"
run_guard --repo "$repo" --recipe "$recipe" --ref origin/main
expect_status 0 "the squash commit passes the check"
expect_contains "all 1 Builds.commit entry is reachable" "counts one reachable entry"

echo "porcelain output and recipe parsing"
multi=$tmp/recipe-multi.yml
cat >"$multi" <<EOF
Builds:
  # a comment
  - versionName: 1.1.0
    versionCode: 2
    commit: $release_commit
    subdir: android
    gradle:
      - yes
    prebuild:
      - sdkmanager 'platforms;android-35'
  - commit: $squash_commit
    versionName: 1.0.0
    versionCode: 1
    subdir: android
EOF
run_guard --repo "$repo" --recipe "$multi" --ref origin/main --porcelain
expect_status 1 "porcelain reports one unreachable entry"
expected=$(printf '1.1.0\t%s' "$release_commit")
if [ "$last_output" = "$expected" ]; then
    pass "porcelain prints only version<TAB>hash"
else
    fail "porcelain output was '$last_output', expected '$expected'"
fi
expect_not_contains "reachable" "porcelain omits the human-readable header"

echo "configurable ref"
custom=$tmp/recipe-custom.yml
write_recipe "$custom" 1.0.0 "$release_commit"
run_guard --repo "$repo" --recipe "$custom" --ref "$release_commit"
expect_status 0 "a custom ref that contains the release commit passes"

echo "missing commit object"
fake=0123456789abcdef0123456789abcdef01234567
fake_recipe=$tmp/recipe-fake.yml
write_recipe "$fake_recipe" 9.9.9 "$fake"
run_guard --repo "$repo" --recipe "$fake_recipe" --ref origin/main
expect_status 1 "a hash absent from the clone fails the check"
expect_contains "not present in this clone" "distinguishes a missing object from a reachable one"

echo "safe fix"
safe=$tmp/recipe-safe.yml
write_recipe "$safe" 1.0.0 "$release_commit"
run_guard --repo "$repo" --recipe "$safe" --ref origin/main --fix --dry-run
expect_status 0 "dry-run validates the tag tree"
expect_contains "tree matches android-v1.0.0" "proves the replacement tree"
expect_contains "sed -i 's/$release_commit/$squash_commit/'" "prints the exact one-line fix"
expect_file_contains "$safe" "$release_commit" "dry-run leaves the recipe unchanged"
expect_file_not_contains "$safe" "$squash_commit" "dry-run does not write the ref commit"

run_guard --repo "$repo" --recipe "$safe" --ref origin/main --fix
expect_status 0 "fix repoints the entry"
expect_file_contains "$safe" "$squash_commit" "recipe now names the squash commit"
expect_file_not_contains "$safe" "$release_commit" "recipe no longer names the dangling commit"
run_guard --repo "$repo" --recipe "$safe" --ref origin/main
expect_status 0 "the rewritten recipe passes the check"

echo "ref with a different tree"
make_repo "$tmp/repo-moved" 2.0.0
printf 'later\n' >"$repo/later.txt"
git -C "$repo" add later.txt
git -C "$repo" commit -q -m "later change"
git -C "$repo" update-ref refs/remotes/origin/main HEAD
moved=$tmp/recipe-moved.yml
write_recipe "$moved" 2.0.0 "$release_commit"
cp "$moved" "$tmp/moved.before"
run_guard --repo "$repo" --recipe "$moved" --ref origin/main --fix --dry-run
expect_status 2 "dry-run refuses when main's tree is not the tag's tree"
expect_contains "tree of android-v2.0.0" "names the tag whose tree was compared"
expect_contains "does not equal tree of origin/main" "prints the tree mismatch"
if cmp -s "$moved" "$tmp/moved.before"; then
    pass "a refused fix leaves the recipe unchanged"
else
    fail "a refused fix changed the recipe"
fi

echo "missing tag"
make_repo "$tmp/repo-no-tag" 3.0.0
git -C "$repo" tag -d android-v3.0.0 >/dev/null
no_tag=$tmp/recipe-no-tag.yml
write_recipe "$no_tag" 3.0.0 "$release_commit"
cp "$no_tag" "$tmp/no-tag.before"
run_guard --repo "$repo" --recipe "$no_tag" --ref origin/main --fix
expect_status 2 "fix refuses without a release tag"
expect_contains "tag android-v3.0.0 is missing" "asks for the tag instead of guessing"
if cmp -s "$no_tag" "$tmp/no-tag.before"; then
    pass "a missing tag leaves the recipe unchanged"
else
    fail "a missing tag changed the recipe"
fi

echo "one unsafe entry aborts every change"
make_repo "$tmp/repo-partial" 4.0.0
blob=$(printf 'other\n' | git -C "$repo" hash-object -w --stdin)
other_tree=$(printf '100644 blob %s\tapp.txt\n' "$blob" | git -C "$repo" mktree)
other_commit=$(printf 'other release\n' | git -C "$repo" commit-tree "$other_tree")
git -C "$repo" tag android-v4.1.0 "$other_commit"
partial=$tmp/recipe-partial.yml
write_recipe "$partial" 4.0.0 "$release_commit" 4.1.0 "$other_commit"
cp "$partial" "$tmp/partial.before"
run_guard --repo "$repo" --recipe "$partial" --ref origin/main --fix
expect_status 2 "an unsafe second entry aborts the fix"
expect_contains "refusing to rewrite 4.1.0" "names the unsafe version"
expect_file_contains "$partial" "$release_commit" "the safe entry was not written early"
expect_file_contains "$partial" "$other_commit" "the unsafe entry is untouched"
expect_file_not_contains "$partial" "$squash_commit" "no replacement was written"

echo "malformed recipe"
bad=$tmp/recipe-bad.yml
cat >"$bad" <<'EOF'
Builds:
  - versionName: 9.9.9
    versionCode: 9
    subdir: android
EOF
run_guard --repo "$tmp/repo-partial" --recipe "$bad" --ref origin/main
expect_status 2 "an entry without commit is a recipe error"
expect_contains "has no commit" "names the incomplete entry"

echo
if [ "$failures" -eq 0 ]; then
    echo "F-Droid commit guard checks passed"
else
    echo "$failures F-Droid commit guard check(s) failed"
fi
exit $((failures > 0))
