#!/usr/bin/env bash
#
# Prints the path to the screenstream APK this suite records with.
#
# The version and SHA-256 are the pin in test/record.py; both come from there so
# there is one place to bump. A file named by SCREENSTREAM_APK wins, but its
# hash is still checked: a different file is a different program. Otherwise the
# APK is downloaded once into test/.cache/ and reused. `--no-record` never
# reaches this script.
#
#   apk=$(bash test/screenstream-apk.sh)
#   SCREENSTREAM_APK=/tmp/screenstream.apk bash test/screenstream-apk.sh
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
read -r version sha256 <<<"$(python3 "$root/test/record.py" pin)"

if [ -n "${SCREENSTREAM_APK:-}" ]; then
    apk=$SCREENSTREAM_APK
    if [ ! -f "$apk" ]; then
        echo "SCREENSTREAM_APK does not name a file: $apk" >&2
        exit 1
    fi
else
    cache=${SCREENSTREAM_CACHE:-$root/test/.cache}
    apk=$cache/screenstream-$version.apk
    if [ ! -f "$apk" ] || ! echo "$sha256  $apk" | sha256sum -c - >/dev/null 2>&1; then
        mkdir -p "$cache"
        download=$cache/.screenstream-$version.apk.$$
        url="https://github.com/MBanucu/screenstream/releases/download/v$version/screenstream-$version.apk"
        echo "downloading screenstream $version from $url" >&2
        if ! curl -fsSL --retry 3 --retry-delay 1 -o "$download" "$url"; then
            rm -f "$download"
            echo "could not download $url" >&2
            exit 1
        fi
        if ! echo "$sha256  $download" | sha256sum -c - >/dev/null 2>&1; then
            rm -f "$download"
            echo "screenstream $version does not match sha256 $sha256" >&2
            exit 1
        fi
        mv "$download" "$apk"
    fi
fi

if ! echo "$sha256  $apk" | sha256sum -c - >/dev/null 2>&1; then
    echo "$apk does not match the pinned screenstream $version sha256 $sha256" >&2
    exit 1
fi
printf '%s\n' "$apk"
