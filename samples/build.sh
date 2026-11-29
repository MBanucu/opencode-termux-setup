#!/usr/bin/env bash
# Builds one sample app into samples/out/<app>.apk without Gradle.
#
#   bash samples/build.sh xterm-a11y
#   bash test/local-build.sh --samples   # builds it
#
# The point of these samples is to be readable and runnable on the device this
# repository was written on, where Gradle's aapt2 has no aarch64 build. The
# pipeline is third_party/termux-apkbuild, vendored verbatim and pinned by
# VERSION (see samples/README.md); this file holds only what is specific to
# this repository: the conventions below, the platform to compile against, the
# xterm assets copied in at build time and the adb watcher. It used to carry its
# own aapt2/javac/d8/package/sign steps; that copy is gone.
#
# Conventions, so each app stays a directory of files and no build config:
#   AndroidManifest.xml   the manifest
#   res/                  optional resources
#   src/                  Java sources
#   assets/               optional assets (xterm-a11y copies the app's copy in)
#   jni/*.c               optional native sources, built into one library named
#                         after the app directory (native-terminal ->
#                         libnative_terminal.so, so System.loadLibrary("native_terminal"))
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
apkbuild=$here/../third_party/termux-apkbuild/bin/apkbuild
[ -x "$apkbuild" ] || {
    echo "missing $apkbuild; restore the vendored tool from third_party/termux-apkbuild/VERSION" >&2
    exit 1
}
"$apkbuild" version >/dev/null || exit 1

# The samples compile against the same platform the app does; the tool's
# defaults for minSdk and the Java release are the values this build always used.
api=35

app=${1:-}
case "$app" in
    all)
        shift
        exec bash "$here/build.sh" xterm-a11y "$@"
        ;;
    test|--test)
        shift
        # One entry for every suite. A second copy of the build order here is how
        # this script and the repository's build loop drifted apart.
        exec bash "$root/test/local-build.sh" --samples "$@"
        ;;
esac
app=${1:?usage: build.sh <app directory>}
dir=$here/$app
[ -f "$dir/AndroidManifest.xml" ] || { echo "no $dir/AndroidManifest.xml" >&2; exit 1; }
[ -d "$dir/assets/xterm" ] || {
    # The WebView sample renders with the same bundle the app ships; copying it
    # at build time keeps one copy of xterm.js in the repository.
    if [ -d "$root/android/app/src/main/assets/xterm" ] && [ -f "$dir/assets/terminal.html" ]; then
        cp -r "$root/android/app/src/main/assets/xterm" "$dir/assets/xterm"
    fi
}
[ -f "$dir/assets/terminal-mono.ttf" ] || {
    # TerminalView loads this from its host's assets. The app ships the one copy
    # the WebView page already uses; a sample gets it at build time the same way
    # it gets xterm.js.
    if [ -d "$dir/assets" ] && [ -f "$root/android/app/src/main/assets/terminal-mono.ttf" ]; then
        cp "$root/android/app/src/main/assets/terminal-mono.ttf" "$dir/assets/terminal-mono.ttf"
    fi
}

# The manifests declare no version, so the tool's defaults (1 / 1.0) are what
# this build has always written.
echo "== $app: apkbuild"
args=(apk --manifest "$dir/AndroidManifest.xml" --sources "$dir/src"
      --out "$here/out/$app.apk" --min-sdk 24 --target-sdk "$api" --release 17)
[ -d "$dir/res" ] && args+=(--res "$dir/res")
[ -d "$dir/assets" ] && args+=(--assets "$dir/assets")
# The library is named after --jni-name with - as _, which is how the samples'
# System.loadLibrary calls are spelled.
[ -d "$dir/jni" ] && args+=(--jni "$dir/jni" --jni-name "$app")
"$apkbuild" "${args[@]}"

# --- adb ----------------------------------------------------------------------
# A build is usually followed by an install, and the wireless-debugging port
# changes between sessions. adb-harness (test/requirements.txt) has the lookup
# and the watcher; this never fails the build, and ADB_CONNECT=0 skips it for an
# offline build.
harness_bin() {
    if [ -x "$root/test/.venv/bin/$1" ]; then
        printf '%s\n' "$root/test/.venv/bin/$1"
    elif command -v "$1" >/dev/null 2>&1; then
        command -v "$1"
    else
        return 1
    fi
}

if [ "${ADB_CONNECT:-1}" != 0 ] && command -v adb >/dev/null; then
    adb_watch=$(harness_bin adb-watch || true)
    adb_connect=$(harness_bin adb-connect || true)
    # Keep the pid and log with the rest of the repository's e2e state instead
    # of an out/ directory relative to wherever the build was started.
    export ADB_WATCH_OUT=${ADB_WATCH_OUT:-$root/test/out}
    if [ -n "$adb_watch" ] && ! "$adb_watch" --status >/dev/null 2>&1; then
        echo "== $app: starting the adb port watcher"
        setsid nohup "$adb_watch" >/dev/null 2>&1 < /dev/null &
    fi
    if adb devices 2>/dev/null | awk 'NR > 1 && $2 == "device" { found = 1 } END { exit !found }'; then
        echo "== $app: adb device already connected"
    elif [ -n "$adb_connect" ]; then
        echo "== $app: looking up the wireless-debugging port"
        "$adb_connect" --timeout 4 2>&1 | sed 's/^/   /' || true
    else
        echo "== $app: adb-harness is not installed; skipping discovery"
        echo "   python3 -m venv test/.venv"
        echo "   test/.venv/bin/pip install -r test/requirements.txt"
    fi
fi
