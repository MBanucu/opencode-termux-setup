#!/usr/bin/env bash
#
# Checks that every Builds.commit in the F-Droid recipe is reachable from a ref.
#
#   tools/check-fdroid-commit.sh
#   tools/check-fdroid-commit.sh --ref origin/main
#   tools/check-fdroid-commit.sh --porcelain
#   tools/check-fdroid-commit.sh --fix
#   tools/check-fdroid-commit.sh --fix --dry-run
#
# A release pull request names its release-branch commit in Builds.commit so the
# version-parity check can pass before the squash merge exists.  After the
# squash merge and branch deletion that hash is not an ancestor of main.  This
# script prints the version and hash, and --fix repoints the entry at the ref
# commit only when the android-v<version> tag has exactly the ref commit's tree.
# --fix --dry-run validates the same replacements and prints the sed commands
# without writing the recipe.
#
# Exit status: 0 all reachable (or fixed), 1 unreachable commits, 2 usage,
# recipe, or repository error.
set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
repo=$root
recipe=$root/fdroiddata/io.github.mbanucu.opencodesetup.yml
ref=origin/main
mode=check
porcelain=0
dry_run=0

usage() {
    sed -n '2,20p' "$0" | sed 's/^# \{0,1\}//'
}

die() {
    printf 'fdroid commit guard: %s\n' "$*" >&2
    exit 2
}

while [ "$#" -gt 0 ]; do
    case "$1" in
        --ref)
            [ "$#" -ge 2 ] || die "--ref needs a value"
            ref=$2
            shift 2
            ;;
        --recipe)
            [ "$#" -ge 2 ] || die "--recipe needs a path"
            recipe=$2
            shift 2
            ;;
        --repo)
            [ "$#" -ge 2 ] || die "--repo needs a path"
            repo=$2
            shift 2
            ;;
        --porcelain)
            porcelain=1
            shift
            ;;
        --fix)
            mode=fix
            shift
            ;;
        --dry-run)
            dry_run=1
            shift
            ;;
        -h | --help)
            usage
            exit 0
            ;;
        *)
            die "unknown option: $1 (try --help)"
            ;;
    esac
done

if [ "$mode" = fix ] && [ "$porcelain" = 1 ]; then
    die "--fix and --porcelain cannot be combined"
fi
if [ "$dry_run" = 1 ] && [ "$mode" != fix ]; then
    die "--dry-run must be combined with --fix"
fi

git -C "$repo" rev-parse --git-dir >/dev/null 2>&1 \
    || die "'$repo' is not a git repository"
[ -f "$recipe" ] || die "missing recipe: $recipe"
git -C "$repo" rev-parse --verify --quiet "$ref^{commit}" >/dev/null \
    || die "ref '$ref' does not resolve to a commit; fetch it first (git fetch origin main)"
ref_commit=$(git -C "$repo" rev-parse "$ref^{commit}")
ref_tree=$(git -C "$repo" rev-parse "$ref_commit^{tree}")
ref_short=$(git -C "$repo" rev-parse --short=12 "$ref_commit")

# Print "version|commit|line" for every entry in Builds.  A new entry
# starts at a list item whose first key is versionName, versionCode or commit;
# the nested gradle and prebuild lists start with "yes" or a command and are
# not entries.  Builds ends at the next column-zero key.
parse_recipe() {
    awk '
        function emit() {
            if (version != "" || commit != "" || commit_line != 0) {
                printf "%s|%s|%d\n", version, commit, commit_line
            }
            version = ""
            commit = ""
            commit_line = 0
        }
        /^Builds:[[:space:]]*(#.*)?$/ { in_builds = 1; next }
        in_builds && /^[^[:space:]#]/ { emit(); in_builds = 0 }
        in_builds && /^[[:space:]]*-[[:space:]]+(versionName|versionCode|commit):/ { emit() }
        in_builds && /^[[:space:]]*(-[[:space:]]+)?versionName:/ {
            value = $0
            sub(/^[[:space:]]*(-[[:space:]]+)?versionName:[[:space:]]*/, "", value)
            sub(/[[:space:]]+#.*$/, "", value)
            sub(/[[:space:]]+$/, "", value)
            version = value
        }
        in_builds && /^[[:space:]]*(-[[:space:]]+)?commit:/ {
            value = $0
            sub(/^[[:space:]]*(-[[:space:]]+)?commit:[[:space:]]*/, "", value)
            sub(/[[:space:]]+#.*$/, "", value)
            sub(/[[:space:]]+$/, "", value)
            commit = value
            commit_line = NR
        }
        END { if (in_builds) emit() }
    ' "$recipe"
}

entries=$(parse_recipe) || die "could not parse $recipe"
[ -n "$entries" ] || die "no Builds entries found in $recipe"

total=0
unreachable=0
fix_versions=()
fix_commits=()
fix_lines=()

if [ "$porcelain" = 0 ]; then
    printf 'F-Droid recipe commit guard: checking Builds.commit against %s (%s)\n' \
        "$ref" "$ref_short"
fi

while IFS='|' read -r version commit line; do
    total=$((total + 1))
    [ -n "$version" ] || die "a Builds entry (commit line ${line:-?}) has no versionName"
    [ -n "$commit" ] || die "Builds entry $version has no commit"

    if git -C "$repo" cat-file -e "$commit^{commit}" 2>/dev/null; then
        if git -C "$repo" merge-base --is-ancestor "$commit" "$ref_commit" 2>/dev/null; then
            if [ "$porcelain" = 0 ]; then
                printf '  ok    %s %s reachable\n' "$version" "$commit"
            fi
            continue
        fi
        reason="not reachable from $ref"
    else
        reason="not present in this clone"
    fi

    unreachable=$((unreachable + 1))
    if [ "$porcelain" = 1 ]; then
        printf '%s\t%s\n' "$version" "$commit"
    else
        printf '  FAIL  %s %s %s\n' "$version" "$commit" "$reason"
    fi
    fix_versions+=("$version")
    fix_commits+=("$commit")
    fix_lines+=("$line")
done <<< "$entries"

entries_word=entries
be=are
if [ "$total" -eq 1 ]; then
    entries_word=entry
    be=is
fi
recipe_display=${recipe#"$repo"/}

if [ "$unreachable" -eq 0 ]; then
    if [ "$porcelain" = 0 ]; then
        printf 'all %d Builds.commit %s %s reachable from %s\n' \
            "$total" "$entries_word" "$be" "$ref"
    fi
    exit 0
fi

if [ "$porcelain" = 1 ]; then
    exit 1
fi

unreachable_be=are
if [ "$unreachable" -eq 1 ]; then
    unreachable_be=is
fi
printf '\n%d of %d Builds.commit %s %s not reachable from %s\n' \
    "$unreachable" "$total" "$entries_word" "$unreachable_be" "$ref"

if [ "$mode" = check ]; then
    printf 'run tools/check-fdroid-commit.sh --fix --dry-run to validate the\n'
    printf 'replacement against each android-v<version> tag tree\n'
    exit 1
fi

# --fix validates every replacement before touching the recipe, so a recipe
# with one safe and one unsafe entry is left exactly as it was.
for i in "${!fix_versions[@]}"; do
    version=${fix_versions[$i]}
    commit=${fix_commits[$i]}
    tag_ref="android-v$version"

    git -C "$repo" rev-parse --verify --quiet "refs/tags/$tag_ref^{tree}" >/dev/null \
        || die "cannot rewrite $version ($commit): tag $tag_ref is missing; fetch tags (git fetch --tags) or create the tag"
    tag_tree=$(git -C "$repo" rev-parse "refs/tags/$tag_ref^{tree}")

    if [ "$tag_tree" != "$ref_tree" ]; then
        die "refusing to rewrite $version ($commit): tree of $tag_ref ($tag_tree) does not equal tree of $ref ($ref_tree); fix by hand"
    fi

    if git -C "$repo" cat-file -e "$commit^{commit}" 2>/dev/null; then
        commit_tree=$(git -C "$repo" rev-parse "$commit^{tree}")
        if [ "$commit_tree" != "$tag_tree" ]; then
            die "refusing to rewrite $version ($commit): commit tree ($commit_tree) does not match $tag_ref ($tag_tree); fix by hand"
        fi
    fi
done

if [ "$dry_run" = 1 ]; then
    printf 'validated %d Builds.commit %s to repoint at %s (%s)\n' \
        "$unreachable" "$entries_word" "$ref" "$ref_commit"
    for i in "${!fix_versions[@]}"; do
        printf '  %s %s -> %s (tree matches android-v%s)\n' \
            "${fix_versions[$i]}" "${fix_commits[$i]}" "$ref_commit" "${fix_versions[$i]}"
    done
    printf 'one-line fix:\n'
    for i in "${!fix_versions[@]}"; do
        printf "  sed -i 's/%s/%s/' '%s'\n" \
            "${fix_commits[$i]}" "$ref_commit" "$recipe_display"
    done
    exit 0
fi

tmp=$(mktemp) || die "mktemp failed"
map=$(mktemp) || die "mktemp failed"
trap 'rm -f "$tmp" "$map"' EXIT

for i in "${!fix_versions[@]}"; do
    printf '%s\t%s\n' "${fix_lines[$i]}" "$ref_commit" >> "$map"
done

awk -v map="$map" '
    BEGIN {
        while ((getline record < map) > 0) {
            split(record, field, "\t")
            replacement[field[1]] = field[2]
        }
    }
    (NR in replacement) {
        line = $0
        if (!sub(/commit:[[:space:]]*[^[:space:]#]+/, "commit: " replacement[NR], line)) {
            printf "fdroid commit guard: no commit value on line %d\n", NR > "/dev/stderr"
            exit 3
        }
        print line
        next
    }
    { print }
' "$recipe" > "$tmp" || die "could not rewrite $recipe"

cat "$tmp" > "$recipe"

while IFS='|' read -r version commit line; do
    git -C "$repo" merge-base --is-ancestor "$commit" "$ref_commit" 2>/dev/null \
        || die "internal error: $version still points at $commit after the rewrite"
done <<< "$(parse_recipe)"

printf 'repointed %d Builds.commit %s in %s\n' \
    "$unreachable" "$entries_word" "$recipe_display"
for i in "${!fix_versions[@]}"; do
    printf '  %s %s -> %s (tree matches android-v%s)\n' \
        "${fix_versions[$i]}" "${fix_commits[$i]}" "$ref_commit" "${fix_versions[$i]}"
done
