# opencode-termux-setup — one-tap installer app

A setup companion for [OpenCode](https://opencode.ai) in Termux, built in the same
shape as [`freebuff-termux-setup`](https://github.com/MBanucu/freebuff-native-termux)'s
setup app: a single Android app, one button, no bundled binaries.

It installs nothing by itself. It explains the download, asks for consent, and
hands exactly one command to Termux via `RUN_COMMAND`:

```
curl -fsSL https://raw.githubusercontent.com/MBanucu/opencode-termux-setup/main/install.sh | bash
```

Every command runs on Termux's background `app-shell` runner, so Termux is never
brought to the front: the screen you are on stays up and each command's output is
printed on the page that started it.

That output is live and it looks like Termux. The command runs under a pseudo
terminal (`script`, when Termux has it), so apt draws its progress bar and colours
programs emit are really produced; the bytes are copied to the app over a
loopback socket while the command runs, so the page fills as apt works rather
than when it exits. The bytes go, unchanged, into the native
[`android-accessible-terminal`](https://github.com/MBanucu/android-accessible-terminal)
view: its emulator reads `\r`, SGR colour, wrapping, cursor movement and
scrollback, so the page behaves as in the Termux window instead of depending on
this app's own escape parsing.

"Uninstall opencode" opens a page instead of a dialog, because removing the
package and deleting the user's data are very different outcomes. The page
preselects **Keep my settings** (`~/.config/opencode` and
`~/.local/share/opencode` survive, so provider authentication and sessions need
no re-setup on reinstall) and offers **Remove everything**, which sends
`uninstall.sh --purge` and says which directories it deletes. The exact command
for the selected choice is always on screen.

## Build

No local Android SDK is needed: CI is the compiler.

```bash
gh workflow run android --repo MBanucu/opencode-termux-setup
gh run watch --repo MBanucu/opencode-termux-setup
```

On Termux, the same build is one command; it finds the SDK, checks platform 35,
build-tools 36.0.0 and the bionic aapt2, and never writes `local.properties`:

```bash
tools/termux-build.sh                       # checkBuildEnv + assembleDebug
tools/termux-build.sh --offline lintDebug assembleDebugAndroidTest
```

[`../docs/termux-build.md`](../docs/termux-build.md) records the wrapper
checksum, the androidTest lockfile and the toolchain (AGP 9.5.2 / Gradle 9.9.2).

The debug APK is uploaded as the `opencode-termux-setup-debug-apk` artifact.
New release assets use `opencode-termux-setup-<version>.apk`; assets already
published under `opencode-setup-*.apk` keep their names.

## Constraints kept from the reference app

- **Three pinned libraries, nothing else.** The app resolves
  `io.github.mbanucu:termux-run-command:0.1.0` (AAR),
  `io.github.mbanucu:termux-result:0.1.0` (JAR) and
  `io.github.mbanucu:android-accessible-terminal:0.3.2` (AAR) from Maven
  Central, pinned in `gradle/libs.versions.toml`, for the Termux `RUN_COMMAND`
  intent and its result and for the terminal view. No AndroidX, no networking,
  no analytics — four small activities plus one `BroadcastReceiver`. The
  terminal is the native GPL-3.0-or-later view; its font is the only file under
  `app/src/main/assets/`.
- **One permission**, `com.termux.permission.RUN_COMMAND`, owned by Termux. It is
  requested at the moment of use, and a denial is explained instead of retried.
- **`allow-external-apps=true`** must be set in `~/.termux/termux.properties`; if
  Termux refuses the intent, the app copies that one line to the clipboard and
  shows it.
- **Android 11+ package visibility** is handled by a `<queries>` entry for
  `com.termux`, otherwise "Termux is installed" is always false.
- **No privileged work.** Adding an apt source and installing a package is the
  installer's job, run with the user's own Termux shell.

## Tests

`app/src/androidTest/` drives the real app through **UI Automator**, which is the
accessibility event stream: waits are `Until.hasObject` / `Until.findObject` /
`Until.gone`, so a step resolves the moment the UI changes instead of after a
sleep, and the nodes a screen reader would see are what the tests match on. No
assertion comes from a screenshot.

The classes are split by dependency in `test/e2e-groups.sh`:

- **`ui`** — `SetupFlowUiTest` and `PermissionDeniedTest`. The main screen offers
  four actions; the install and uninstall pages name their command and what they
  change (sizes and repository for install), and cancel leaves them without a
  side effect; the uninstall page offers keeping settings or deleting them, has
  keeping preselected, swaps the command to `--purge` when deleting is chosen,
  and sends nothing while being read. `PermissionDeniedTest` runs on its own
  because revoking a dangerous permission kills the process the runner lives in:
  Android asks for `com.termux.permission.RUN_COMMAND`, and a denial produces the
  explanation with a link to the app settings. None of this downloads opencode,
  so it runs on the hosted x86_64 emulator.
- **`pty`** — `TerminalHeightTest`, `PtySizeTest`, `PtyRenderingTest`,
  `PtyResizeTest` and `NativeTerminalTest`: terminal geometry, the PTY
  width/height a command actually sees, raw escape rendering, live resizing, and
  the native surface: rendering, scrollback, copy-all, typing and
  alternate-screen input, and the resize path. They run commands in Termux but
  install nothing, so they also run in `--ui-only`.
- **`install`** — `SetupFlowInstallTest`. **Remove really removes**: it presses
  the page's action, waits for Termux's output, then asks "Check setup" until
  Termux reports `opencode is not installed`; **Start setup really installs**:
  after that removal it downloads and installs opencode again and passes only
  once Termux reports a version with `exit code 0`; **adb parity** starts
  `AdbCommandActivity` the way a script would and requires Termux's real answer
  in `last-result.txt`, plus a refusal for an unknown command. This group needs
  aarch64/Bionic Termux and the real package, and is refused by `--ui-only`.

Both real operations are asynchronous in Termux, so their budget is measured in
what they actually do: up to 5 minutes for a removal (apt lock and package swap)
and up to 15 minutes for a reinstall (a 70 MB download over mobile data). A check
that answers while the work is still running is ignored rather than trusted -
the test asks again, and only a check started after the work finished counts.

```bash
cd android && ./gradlew assembleDebug assembleDebugAndroidTest
bash ../test/android-e2e.sh              # full suite: needs aarch64 Termux
bash ../test/android-e2e.sh --ui-only    # ui + pty only, no opencode install
bash ../test/android-e2e.sh --ui-only --list   # selection without a device
```

Expect several minutes for the full suite: it uninstalls and reinstalls the real
package. `--ui-only` is the only mode a hosted x86_64 emulator can run; it fails
rather than silently skipping if an install-dependent test is selected, and it
never calls the installer. CI compiles both APKs on every push and pull request
(`assembleDebugAndroidTest`) and uploads the test APK, so a test that stops
compiling cannot land.

The split is the two-tier gate: hosted `ui-only` (`.github/workflows/emulator-ui.yml`)
covers UI and pty, and the self-hosted `android-arm64` job (`.github/workflows/e2e-arm64.yml`)
runs the full suite on a `v*` tag before the release is created. The release must
not be published until that run is green. A missing arm64 runner leaves the full
job queued, not green. `bash test/e2e-groups-test.sh` verifies the classification
and the `--ui-only` refusal without a device.

Install the app and the test APK **from the same artifact set**. CI mints a fresh
debug keystore on every run, so a test APK from one run does not match an app APK
from another, and `am instrument` refuses with `does not have a signature
matching the target`.

## From adb

`AdbCommandActivity` is exported so every action is reachable from a script; it
sends the same commands the buttons do and writes the answer to
`last-result.txt` in the app's external files directory (also logged as
`ADB_RESULT`).

```bash
adb shell am start -n io.github.mbanucu.opencodesetup/.AdbCommandActivity -e command check
adb shell cat /sdcard/Android/data/io.github.mbanucu.opencodesetup/files/last-result.txt
adb shell am start -n io.github.mbanucu.opencodesetup/.AdbCommandActivity -e command uninstall --ez purge true
```

Two files exist for exactly this: `events.log` is one timestamped line per event
(page opened, command sent, each chunk received, the result, a refusal), and
`live-output.txt` is the text the terminal is showing right now.

```bash
adb shell cat /sdcard/Android/data/io.github.mbanucu.opencodesetup/files/events.log
```

The end-to-end suite quotes both in its failure messages, so a red run explains
itself without reproducing it.

While a command runs, the page also rewrites `live-output.txt` in the same
directory with the text the terminal is showing, so a script can follow progress
instead of waiting for the answer:

```bash
adb shell cat /sdcard/Android/data/io.github.mbanucu.opencodesetup/files/live-output.txt
```

It is an activity rather than a broadcast receiver because starting a service in
another app from a background receiver is refused on modern Android, so the
dispatch has to happen while this app is in the foreground. `command` takes
`install`, `uninstall` or `check`; `purge` turns the uninstall into
`uninstall.sh --purge`. Because it is exported, any app on the device can start
it - it can only do what Termux allows, and every command still runs in Termux
under the user's own shell.

## Layout

```
app/src/main/java/io/github/mbanucu/opencodesetup/
  PageActivity.java       # shared page: text, inline notice, native terminal
  MainActivity.java       # the four actions and the check output
  InstallActivity.java    # consent page, prints the install output
  UninstallActivity.java  # keep-or-delete page, one command per choice
  AdbCommandActivity.java # the same actions for adb, answers through a file
  Commands.java           # the command strings, defined once
  TermuxCommands.java     # the wrapper text; sends TermuxCommand's intent
  RunCommandReceiver.java # formats TermuxResult for the page and last-result.txt
app/src/main/assets/      # terminal-mono.ttf for the native view
app/src/main/res/values/  # strings (all user-facing text), theme
```
