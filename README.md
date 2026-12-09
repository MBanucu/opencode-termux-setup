# opencode on Termux (Android / aarch64)

![An opencode session in Termux: the prompt "Write a haiku about a phone that codes", the agent's thought block, its answer — "Small screen starts to glow / Logic blooms beneath my thumbs / Phone writes its own code" — and the footer showing Big Pickle Default](docs/images/termux-session.png)

How to install [OpenCode](https://opencode.ai) — the open-source AI coding agent — **natively** inside Termux, with no proot, no glibc-runner and no patchelf shims. Updates arrive through `pkg upgrade` like any other Termux package.

Verified on the device this repo was written on:

| | |
|---|---|
| Platform | Termux on Android 15 (API 35) |
| Architecture | `aarch64` |
| Termux prefix | `/data/data/com.termux/files/usr` |
| Installed | `opencode v2.4.2` (native Bionic, ~209 MB) |
| Command | `$PREFIX/bin/opencode` |

The setup projects span several repositories; [`docs/workspace.md`](docs/workspace.md)
maps which repository owns which layer, the CI jobs, and the release checklist.

## Quick install

```bash
curl -fsSL https://raw.githubusercontent.com/MBanucu/opencode-termux-setup/main/install.sh | bash
```

Or clone and run it:

```bash
git clone https://github.com/MBanucu/opencode-termux-setup.git
cd opencode-termux-setup
bash install.sh
```

### Or tap a button (Android app)

`android/` contains **opencode-termux-setup**, a setup app built on the shared [`termux-setup-framework`](https://github.com/MBanucu/termux-setup-framework): it bundles nothing, shows what will be downloaded, and hands Termux commands pinned to the app's release tag, with the script's SHA-256 checked before anything runs. Install the APK from [Releases](../../releases/latest); the app opens on **Overview**, which summarises Termux readiness, offers the primary action (**Install opencode**, or **Reinstall opencode** once opencode is installed; the status card carries **Check now**), and carries the app's own **Open opencode** and **Open Termux** shortcuts. The hamburger menu switches between **Overview**, **Setup**, **Tools**, **Help** and **About**, and repeats the two shortcuts under **App actions**. **Setup** holds the install or reinstall, **Check setup**, **Uninstall** and **Refresh** actions; **Tools** holds **Diagnostics**; **About** shows the app and framework versions. Install output streams onto the page line by line — under a pseudo terminal, progress bars and colours included — while Termux runs it in the background, and **Uninstall** opens the framework's page where you choose whether to keep your credentials, sessions and settings or delete them along with the package and its APT repository. **Open opencode** starts the TUI in the app's native footer-key terminal, and **Open Termux** brings Termux itself forward.

It needs Termux's `allow-external-apps=true` in `~/.termux/termux.properties`; the shared preflight reports Termux, its `RUN_COMMAND` permission and that setting, and explains what to change.

### Or from adb

The setup actions are scriptable, so they can run headless:

```bash
adb shell am start -n io.github.mbanucu.opencodesetup/.AdbCommandActivity -e command check
adb shell cat /sdcard/Android/data/io.github.mbanucu.opencodesetup/files/last-result.txt
# opencode v2.3.2
# exit code 0

adb shell am start -n io.github.mbanucu.opencodesetup/.AdbCommandActivity \
  -e command uninstall --ez purge true
```

`-e command` takes `install`, `uninstall` or `check`; `--ez purge true` makes an
uninstall delete credentials, sessions and settings instead of keeping them.
`check` fills `last-result.txt` with Termux's real answer, while install and
uninstall report that the command was sent - they run on Termux's background
`app-shell` runner, whose result is reported through the app.

### Building and testing on the device

The workflow in `.github/workflows/android.yml` is still the compiler of record, but a change can be built and checked here without pushing. The Gradle build is one command: `tools/termux-build.sh` finds `$HOME/android-sdk`, refuses to run without platform 35, build-tools 36.0.0 and Termux's bionic aapt2, and passes the aapt2 override only for this process. It never writes `local.properties`.

```bash
tools/termux-build.sh                       # checkBuildEnv + assembleDebug
tools/termux-build.sh --offline lintDebug assembleDebugAndroidTest
tools/termux-build.sh --check               # print the resolved SDK and aapt2
```

`android/local.properties.example` is the manual alternative for an IDE. [`docs/termux-build.md`](docs/termux-build.md) records the toolchain (AGP 9.5.2 / Gradle 9.9.2), the wrapper checksum, the androidTest lockfile and the measured configuration-cache times.

The device suite needs the adb tools from [`test/requirements.txt`](test/requirements.txt) in a local venv; the first install is the only step that needs the network:

```bash
pkg install aapt2                 # Google only ships aapt2 for x86_64
python3 -m venv test/.venv
test/.venv/bin/pip install -r test/requirements.txt
bash test/local-build.sh          # build, then the app and sample suites
```

`test/requirements.txt` pins `adb-harness[mdns]`, which supplies the `adb-connect` and `adb-watch` commands: discovery and reconnection are its job, and `test/android-e2e.sh` calls `test/.venv/bin/adb-connect` (or a console script on `PATH`) before the suite. The harness documents exit `0` connected, `1` no service, `2` usage and `3` missing prerequisite; version 0.2.3 still reports a missing `python-zeroconf` as `1`, so the e2e script checks `adb` and `zeroconf` itself and exits `3` with an install hint before discovery runs.

The same pin installs `test-timings`, the published tool behind the ETA, history and steps output (it also carries a `check` regression gate, not wired into this suite yet). `test/android-e2e.sh` runs `test/.venv/bin/test-timings` (or a console script on `PATH`) with `--db test/.timings.db`; there is no copy under `test/`, and `test/timings-pin-test.sh` fails if one comes back or the pin moves. Without it the suite still runs, just without the timing history and estimate. Its commands can be run by hand:

```bash
test/.venv/bin/test-timings history --db test/.timings.db
test/.venv/bin/test-timings eta --class <class> --run <id> --log <log> --db test/.timings.db
```

To keep a later run offline, reuse the venv or cache both wheels:

```bash
test/.venv/bin/pip download -r test/requirements.txt -d test/.deps
test/.venv/bin/pip install --no-index --find-links test/.deps -r test/requirements.txt
```

On the aarch64 phone this cache does not work for `zeroconf`: there is no
cp314 wheel, so `pip download` tries to build it. The phone already has
`zeroconf` installed, so create the venv with `--system-site-packages` and
install the two pinned packages normally:

```bash
python3 -m venv --system-site-packages test/.venv
test/.venv/bin/pip install -r test/requirements.txt
```

`test/timings-pin-test.sh` checks the pin without a network or a device, so it runs in CI's fast `metadata` job.

`test/local-build.sh` finds the SDK, writes the git-ignored `android/local.properties`, points the Android Gradle Plugin at Termux's aarch64 `aapt2`, and hands both APKs to `test/android-e2e.sh`. Both APKs must be built by the same run: CI signs each one with its own throwaway debug keystore, so a locally built app paired with a CI test APK fails immediately with a permission denial. A local build is also not byte-identical to CI's, because aapt2 16.0.0.4 packages resources differently — the reproducible release job stays the authority for that. `bash test/adb-watch-test.sh` checks that the installed watcher reconnects after the transport drops.

The Gradle-free sample apps, their build pipeline and the vendored `termux-apkbuild` tool moved to [`MBanucu/android-accessible-terminal`](https://github.com/MBanucu/android-accessible-terminal) with the terminal view.

### Two e2e tiers: hosted UI/pty, self-hosted full setup

The instrumented suite is split by dependency in [`test/e2e-groups.sh`](test/e2e-groups.sh). The CI check name says which tier a green result covered:

| Group | Needs | Runs where |
|---|---|---|
| `ui` | Termux installed; no opencode, no installer | hosted x86_64, `--ui-only` |
| `pty` | Termux with `script`/`stty`; no opencode | hosted x86_64, `--ui-only` |
| `install` | aarch64 Termux, network, the real opencode package | self-hosted `android-arm64` only |

```bash
bash test/android-e2e.sh                     # full suite, needs an arm64 device
bash test/android-e2e.sh --ui-only           # app shell, consent, uninstall, pty
bash test/android-e2e.sh --ui-only --only io.github.mbanucu.opencodesetup.PtyRenderingTest
bash test/android-e2e.sh --ui-only --list    # print the selection, no device
bash test/e2e-groups-test.sh                 # check the split and refusal logic
```

`--ui-only` selects the `ui` and `pty` phases and **refuses** an install-dependent class or method instead of running it and skipping assertions. The install phase is never merely skipped: in full mode `test/android-e2e.sh` requires the `install` class's exact test count, and in UI mode it refuses the group before touching adb.

The hosted job is [`emulator-ui.yml`](.github/workflows/emulator-ui.yml), named **`ui-only`**, on `push` to `main` and `workflow_dispatch`. It boots an API 35 `google_apis` x86_64 AVD with KVM, installs a debuggable Termux (for `RUN_COMMAND` and the PTY), asserts opencode is absent, and uploads every phase's instrumentation output. It is not the setup-flow gate and must not be labelled as one. Its `script:` is one command that calls `.github/scripts/emulator-ui.sh`, because the action splits `script` on newlines and runs each line in its own shell; `test/emulator-script-test.py` fails, without a device, if a multi-line block or a missing/non-executable script file comes back.

The full gate is [`e2e-arm64.yml`](.github/workflows/e2e-arm64.yml), on the self-hosted `android-arm64` runner, and it runs **on a `v*` tag push** (or by manual dispatch of such a tag), before any GitHub release exists. The tag starts the run, and the release must not be created until the run for that tag is green: the ref is the tag, so the tested tree is the only tree that can be published. It does not run on pull requests or on every merge: the runner is the maintainer's phone, and a run wakes and unlocks it and removes and reinstalls the real opencode package. A manual dispatch from `main` fails a guard step instead of greening a tag that was never run. That also means it cannot be a required status check, which only applies to pull requests. If the runner is offline the job stays **queued and blocked**, never succeeded; do not add `continue-on-error`, an x86_64 fallback, or a conditional skip - any of those would green the gate without the real install.

Before it builds anything, the preflight requires exactly one authorised adb transport. A phone can be attached twice (its USB serial and a stale `127.0.0.1:5555` from an earlier wireless session); the job then fails with `adb sees N devices; disconnect the stale transport`, prints `adb devices -l`, and does not start the build. On success the selected serial is exported as `ANDROID_SERIAL`, so every later step addresses that device instead of relying on adb's single-device default. `test/adb-preflight-test.sh` covers the parsing and both refusal paths without a device.

Neither hosted job can prove the full flow. opencode-bionic is an aarch64 **Bionic** build, `install.sh` rejects any other `uname -m`, and an x86_64 emulator cannot execute that ELF. API 35 ARM translation is for APK native libraries, not for a Termux userspace running aarch64 ELF binaries; treating a translated install as a pass would be a false green. The full suite needs a real aarch64 phone, which is that self-hosted runner.

On GitHub, every pull request runs the fast `F-Droid metadata` job and `build debug apk`, which compiles the app, the instrumentation APK and the unit tests. Select both as required status checks in branch protection. There is no `paths:` filter on `pull_request`, so a docs-only PR reports the same checks instead of waiting forever. The reproducible release build and the Termux smoke build still run only on pushes (including tags) and manual dispatch; the full e2e job is the tag gate that must be green before the release is created. A version-bump PR normally names an `android-v*` tag that is created when the release is tagged, so the PR run prints a `warn` for a missing tag while the same state on `main` fails; run either mode locally with:

```bash
bash test/fdroid-metadata-test.sh                        # strict, as on main
ALLOW_MISSING_TAG=1 bash test/fdroid-metadata-test.sh    # as on a pull request
```

Every suite run is recorded instead of taking screenshots. `test/android-e2e.sh` records through [screenstream](https://github.com/MBanucu/screenstream), not `screenrecord`: it installs the pinned APK (`0.5.1`, SHA-256 pinned in `test/record.py`, downloaded once into `test/.cache/` or named by `SCREENSTREAM_APK`) and writes one run folder under the git-ignored `test/recordings/<run>/`. `--no-record` skips it and needs neither the APK nor `screenstream-client`.

The folder is the screenstream contract, not a bespoke sidecar: `run.json` (source, version, APK SHA, `recording_from_ns`, `mark_clock`, marks, gestures, artifacts, restore bookkeeping), `screen.mp4` (fragmented MP4), `screen.frames.csv` (`number,pts_ms,device_ns` for every frame), and the UI recorder's `index.csv`, `events.ndjson`, `ui-NNNNN.json`, `latest.json` and `actions.jsonl`. `ui_record` is on for the whole run, so a failing test has the accessibility tree at the moment it failed, not only the pixels. The suite's custom `RecordingTestRunner` connects UI Automator with `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`; without it, Android stops screenstream's accessibility service as soon as the first `UiDevice` appears.

A milestone is one `ui_marker` control call from the instrumentation, made by `TestMilestones.mark(...)` through UI Automator's shell identity. The reply's `device_ns` is stored unchanged in `run.json`; its position in the MP4 is `device_ns - recording_from_ns`, and `screen.frames.csv` names the exact recorded frame. If the reply carries no clock (no run, or the provider refused), the mark falls back to the test process's `SystemClock.elapsedRealtimeNanos()` - the same device clock the recorder uses - and `run.json` records `mark_clock`, each mark's `via`, and `fallback_marks` so the substitution is explicit. There is no host/device clock fit and no `/proc/uptime` reading. Nothing is extracted during a run: `python3 test/frames.py list test/recordings/<run>` prints the milestones and their frames, `python3 test/frames.py extract test/recordings/<run> --names installed --out $TMPDIR/frames` (or `--all`, `--at 12.5,40`) writes the PNGs, and `python3 test/frames.py idle test/recordings/<run>` lists the spans where nothing on screen moved, by subtracting the video from itself. Each still span is reported as either work — inside a window a test declares with `TestMilestones.busy(...)`, like the real uninstall and install — or latency, the wait between an action and the page it opens; only the second is time the app could save. `test/recording-check.py` verifies the artifact at the end of a recorded run, and CI uploads the run folder and the extracted frames.

Both CI tiers record: the hosted `ui-only` emulator job and the self-hosted arm64 full suite. The full arm64 suite still needs a real aarch64 phone, so a PR cannot link that run; the hosted job proves the same recording, milestone-map and `frames.py` path on an API 35 emulator.

`.github/workflows/setup-recording.yml` is a third, manual-only recording whose only output is `opencode-setup-mp4`: the setup flow in one continuous take. It runs on the arm64 phone, removes opencode first and runs only
`SetupRecordingTest` through `test/android-e2e.sh --only`, so the MP4 starts on an uninstalled Overview, shows the consent and the live install, and ends on the verified status. The workflow file must be on the default branch before GitHub can dispatch it; `--ref` then chooses the branch or tag that is recorded. It is diagnostic evidence, not a release gate.

The newest take is also uploaded to the rolling [`setup-recording` prerelease](https://github.com/MBanucu/opencode-termux-setup/releases/tag/setup-recording) as `opencode-setup.mp4`. That link plays in the browser, where an artifact has to be downloaded and unzipped first; each run replaces the asset, so the URL stays the same. The artifact keeps the per-run copy.

F-Droid packaging lives in [`fdroiddata/`](fdroiddata/): the metadata recipe, the submission notes, and the reproducibility settings the release build uses.

Then:

```bash
opencode auth      # connect a model provider
cd ~/my-project
opencode           # start the TUI
```

## Why the official install commands do not work here

Upstream only publishes **glibc** and **musl** Linux binaries. Termux runs on Android's **Bionic libc**, so every "normal" method fails on this device:

| Method | Result on Termux |
|---|---|
| `curl -fsSL opencode.ai/v2/install \| bash` | Downloads a glibc binary, then `cannot execute: required file not found` (interpreter `/lib/ld-linux-aarch64.so.1` does not exist) |
| `npm install -g @opencode/cli` | `EBADPLATFORM` — the package declares `os: darwin,linux,win32`, and `android` is not in the list |
| `npm install -g opencode-ai` | Postinstall looks for `opencode-android-arm64`, which is never published |
| `brew` / `pacman` / `scoop` | Not available in Termux |

Forcing it through `--force`, or wrapping the glibc binary, works only partially and breaks on the next `opencode upgrade`.

Also note that `opencode` is **not in the official Termux repositories yet** — `termux-main`, `termux-glibc` and `tur-repo` carry no such package, so on a stock Termux `pkg install opencode` fails with `E: Unable to locate package opencode`. Upstream packaging is in review: [termux/termux-packages#32643 `addpkg(main/opencode)`](https://github.com/termux/termux-packages/pull/32643) (open since 2026-10-15, awaiting review; tracking issue [#25387](https://github.com/termux/termux-packages/issues/25387)). If that PR is merged and built, the third-party source below is no longer needed.

## What actually works: a native Bionic package

[bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic) builds OpenCode for Android/aarch64 against Bionic and publishes it in a **signed apt repository**, with `stable`, `v1` (legacy 1.x line) and `dev` channels. That is what `install.sh` uses.

Manual equivalent, if you would rather see every step:

```bash
mkdir -p "$PREFIX/etc/apt/trusted.gpg.d" "$PREFIX/etc/apt/sources.list.d"

curl -fsSL https://bd-loser.github.io/opencode-bionic/opencode-bionic.gpg \
  -o "$PREFIX/etc/apt/trusted.gpg.d/opencode-bionic.gpg"

echo "deb [arch=aarch64] https://bd-loser.github.io/opencode-bionic stable main" \
  > "$PREFIX/etc/apt/sources.list.d/opencode-bionic.list"

pkg update -y
pkg install -y opencode
opencode --version    # opencode v2.3.2
```

## Daily use

```bash
opencode auth                 # store provider credentials
opencode models               # list available models
opencode                      # TUI in the current directory
opencode run "explain this repo"
opencode session list
```

## Update, switch channel, remove

```bash
pkg upgrade opencode                                   # update in place
bash install.sh v1                                     # legacy 1.x line
bash install.sh dev                                     # bleeding edge
pkg uninstall opencode                                 # remove the program
rm "$PREFIX/etc/apt/sources.list.d/opencode-bionic.list"   # optional: drop the repo
```

## Troubleshooting

**`Waiting for cache lock ... held by process N (apt)`** — another `apt`/`pkg` run still holds the dpkg lock (a background update, an interrupted install). Wait for it, or check and repair:

```bash
ps -ef | grep -E 'apt |dpkg' | grep -v grep
dpkg --configure -a
```

**`pkg install` says the package is unavailable** — the repo list was not read. Re-run `pkg update -y`, and confirm `$PREFIX/etc/apt/sources.list.d/opencode-bionic.list` exists.

**`cannot execute: required file not found` after install** — an older glibc install is still shadowing the native one in `PATH` (`~/.opencode/bin/opencode`, added to `~/.bashrc` by the official script). Remove that directory and the line pointing to it, then run `hash -r`.

**Running from `/sdcard`** — shared storage is mounted `noexec`; keep projects under `$HOME`.

## Other options on Android

| Approach | Trade-off |
|---|---|
| This repo — native Bionic apt package | Fast, no chroot, updates via `pkg`; build comes from a community project |
| `proot-distro install debian`, then the official installer inside | Upstream binaries, larger and slower, files live inside the rootfs |
| `@opencode/cli` with `--force` | Bypasses platform checks and the generated wrapper needs manual fixes |
| SSH from Termux into a Linux box | Official builds, needs another machine |

## Credits

The packaging work belongs to [bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic) (MIT). OpenCode itself is [anomalyco/opencode](https://github.com/anomalyco/opencode) (MIT). The app's terminal is [android-accessible-terminal](https://github.com/MBanucu/android-accessible-terminal) (GPL-3.0-or-later). This repo only documents and automates the install for this device.

## Terminal view

The native accessible terminal view lives in its own repository,
[MBanucu/android-accessible-terminal](https://github.com/MBanucu/android-accessible-terminal),
under **GPL-3.0-or-later**, and is published to Maven Central as
`io.github.mbanucu:android-accessible-terminal` (0.3.4 is the pinned release).
The shared framework and this app both use it: the setup result pages get its
read-only pane, and the interactive opencode page gets its editable prompt,
native keyboard/raw-input path and bracketed paste. `0.4.0` removed the
xterm.js fallback. [`docs/terminal-module-roadmap.md`](docs/terminal-module-roadmap.md)
records the migration. That repository at the pinned version is the
corresponding source for the library.

## Licence

This repository — `install.sh`, `uninstall.sh`, the documentation and the Android app under `android/` — is **GPL-3.0-or-later**. The full text is in [`LICENSE`](LICENSE). opencode and the packages built by bd-loser/opencode-bionic keep their own MIT licence; neither is redistributed here.

The release history is in [`CHANGELOG.md`](CHANGELOG.md).
