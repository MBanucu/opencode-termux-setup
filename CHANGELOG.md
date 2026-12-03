# Changelog

All notable changes to this project are recorded here. The format follows
[Keep a Changelog 1.1.0](https://keepachangelog.com/en/1.1.0/) and versions
follow [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.6.3] - 2026-12-03

### Changed

- The setup screens follow the system dark mode with a fixed day and night
  palette, including the status-bar icon appearance, and accent and destructive
  fills are lifted until their labels meet the WCAG AA contrast floor (framework
  [#55](https://github.com/MBanucu/termux-setup-framework/issues/55),
  [#70](https://github.com/MBanucu/termux-setup-framework/issues/70)). The
  uninstall choice rings use the resolved palette, so the unchecked option stays
  visible at night (framework
  [#81](https://github.com/MBanucu/termux-setup-framework/issues/81)), and the
  help, destructive-confirm and stop/stay dialogs use a matching platform theme
  instead of a white sheet over a night page (framework
  [#82](https://github.com/MBanucu/termux-setup-framework/issues/82)).
- Consent and uninstall keep the exact command in a fixed-height, scrollable
  monospace card: the full string stays selectable and copyable, the first
  SHA-256 is repeated on its own line, and sources open as links. Primary and
  Cancel stay in a fixed action bar below the page scroll, so a long command no
  longer pushes them away (framework
  [#49](https://github.com/MBanucu/termux-setup-framework/issues/49)).
- Overview can run the safe check directly, and its primary action follows the
  installed/unknown state: an installed app offers **Reinstall opencode**, while
  **Check now** sits in the status card (framework
  [#50](https://github.com/MBanucu/termux-setup-framework/issues/50)).
- Help rows expand in place with a chevron, and the list is compact enough to
  reach the last row (framework
  [#52](https://github.com/MBanucu/termux-setup-framework/issues/52)).
  Contextual help is one concise info control per card or action group, with
  **Learn more in Help** and a Back path to the page that opened it; the dialog
  and Help row share one explanation (framework
  [#54](https://github.com/MBanucu/termux-setup-framework/issues/54)).
- The About page has one heading, a quieter support action and user-facing
  labels, including `versionName · build versionCode` and **Agent** (framework
  [#53](https://github.com/MBanucu/termux-setup-framework/issues/53)).
- Page content stops at a 600dp column and is centred on tablets and in
  landscape, with the readiness card, text measure and action buttons inside
  it; phone portrait keeps its full-width layout. The run and result terminals
  keep the same grid width inside that column (framework
  [#56](https://github.com/MBanucu/termux-setup-framework/issues/56)).
- The menu is an anchored drawer with a scrim, rounded corners, elevation, a
  short open/close animation and a phone/tablet width decision. The current-page
  mark, app actions and version footer are unchanged; Back and the scrim close
  it (framework
  [#57](https://github.com/MBanucu/termux-setup-framework/issues/57)).

### Fixed

- The setup app uses `termux-setup-framework` 0.3.4: a check's parsed status and
  verdict share one **Result** card, so a status-only check no longer shows the
  raw output pane or **Copy output** and offers **Check again** instead
  (framework
  [#64](https://github.com/MBanucu/termux-setup-framework/issues/64),
  [#75](https://github.com/MBanucu/termux-setup-framework/issues/75)).
- Back on the running stage opens the stop/stay dialog, Back on consent or
  uninstall cancels without sending, and Back on a result returns to the page
  that started the command (framework
  [#59](https://github.com/MBanucu/termux-setup-framework/issues/59)).
- A check result returns to the Overview or Setup page that offered the check
  and refreshes its status; install, open and uninstall results still return to
  Setup, and the result menu remains the explicit way to choose another page
  (framework
  [#67](https://github.com/MBanucu/termux-setup-framework/issues/67)).
- Page scroll positions survive a re-render (framework
  [#61](https://github.com/MBanucu/termux-setup-framework/issues/61)).
- A successful check no longer shows the internal `SETUP_*` output block; the
  raw pane remains available when it adds information (framework
  [#58](https://github.com/MBanucu/termux-setup-framework/issues/58)).
- The UI test treats **Check again** as the end of a check, after the failure
  verdict, so a status-only check is not mistaken for a hang. Install and
  uninstall still wait for their own result text.

## [0.6.2] - 2026-12-03

### Fixed

- The result page uses `termux-setup-framework` 0.3.3 and
  `android-accessible-terminal` 0.3.4: the read-only output pane shrinks to its
  content instead of leaving blank rows, **Copy output** is the icon in the
  OUTPUT title row, **Done** is gone, and the hamburger is available on the
  result page. Back returns to Setup, and a menu destination leaves the result
  ([framework #45](https://github.com/MBanucu/termux-setup-framework/issues/45),
  [AAT #82](https://github.com/MBanucu/android-accessible-terminal/issues/82)).
- A destructive uninstall now asks for confirmation with the exact command, and
  Diagnostics can be copied or shared as a support report (framework
  [#48](https://github.com/MBanucu/termux-setup-framework/issues/48),
  [#51](https://github.com/MBanucu/termux-setup-framework/issues/51)).
- The `full e2e (arm64)` preflight now refuses zero or several adb transports
  before building or testing, prints `adb devices -l`, and exports the selected
  serial as `ANDROID_SERIAL` for the rest of the job. A stale wireless transport
  beside the USB one used to fail later as "more than one device/emulator"
  (#147).

## [0.6.1] - 2026-12-03

### Fixed

- The app now uses `termux-setup-framework` 0.3.2 and
  `android-accessible-terminal` 0.3.3, so diagnostics output renders in an AAT
  pane inside a plain dialog, the result replays at the live terminal grid
  width after layout, and dragging inside the result terminal scrolls its
  history while the page stays put (#140,
  [framework #34](https://github.com/MBanucu/termux-setup-framework/issues/34)).
- The install result page now replays the PTY streamed during the run from
  `termux-setup-framework` 0.3.1, so carriage-return progress redraws in place
  instead of appearing as duplicate rows; **Copy** still uses the logical
  result text without terminal control bytes (#140,
  [framework #35](https://github.com/MBanucu/termux-setup-framework/issues/35)).

## [0.6.0] - 2026-12-02

### Changed

- The setup app now uses `termux-setup-framework` 0.3.0: Overview, Setup,
  Tools, Help and About are separate pages behind the hamburger menu, and
  **Open opencode** / **Open Termux** are host actions on Overview and under
  **App actions** instead of buttons injected into the removed single home
  page (#130).

## [0.5.3] - 2026-12-02

### Fixed

- The uninstall UI test probes whether a control is on screen with the same UI
  Automator API that performs the waits, so a button below the fold is scrolled
  into view before it is clicked (#120). This is a test-only change; app
  behaviour is unchanged.

0.5.3 supersedes the tagged-but-unpublished 0.5.0, 0.5.1 and 0.5.2: their tags
stay immutable, and 0.5.3 fixes the arm64 release gate. The app is unchanged
since 0.5.0.

## [0.5.2] - 2026-12-02

### Fixed

- The uninstall UI test scrolls the rebuilt page to its end before clicking
  **Cancel**, so the button is reachable on tall arm64 screens instead of
  being treated as already visible just below the fold (#116). This is a
  test-only change; app behaviour is unchanged.

0.5.2 supersedes the tagged-but-unpublished 0.5.1: the 0.5.1 tags stay
immutable, and its arm64 e2e failure is fixed here.

## [0.5.1] - 2026-12-02

### Fixed

- The uninstall UI test waits for the rebuilt radio controls before reading or
  clicking them, removing the deterministic race that failed the 0.5.0 tag's
  full arm64 e2e run twice (#109). This is a test-only change; app behaviour is
  unchanged.

0.5.1 supersedes the tagged-but-unpublished 0.5.0: the 0.5.0 tags stay
immutable, and its e2e failure is fixed here.

## [0.5.0] - 2026-12-02

### Changed

- The setup app now uses `termux-setup-framework` 0.2.1 for the home/preflight,
  consent, check, result and uninstall pages; this app supplies the opencode
  recipe and its native footer-key terminal (#98).
- `termux-setup-framework` is pinned to 0.2.1, which fixes LF-only command
  output rendering as a staircase in the shared result terminal (#101).
- The setup app downloads `install.sh` and `uninstall.sh` from the pinned
  `android-v0.5.0` release tag and verifies their SHA-256 before running them;
  a mismatch fails instead of falling back to `main` (#95).
- GitHub Actions builds run on Temurin 21; the app's bytecode target stays
  Java 17 (#99).
- `tools/release-sign.sh` now refuses to sign unless the latest `android` and
  `e2e-arm64` workflow runs for the tag's commit are completed successful;
  a newer red or queued run is not hidden by an older green one, and
  `--skip-gate` is an explicit emergency bypass (#86).
- The setup app is named `opencode-termux-setup` in the launcher, F-Droid
  metadata, fastlane listing, CI artifacts and docs. The applicationId
  `io.github.mbanucu.opencodesetup` and already-published release assets are
  unchanged (#64).

## [0.4.1] - 2026-12-01

### Fixed

- The shared PTY cases now assert the native view's behaviour: CRLF probes,
  logical lines that keep every character, scrollback order, and the native
  grid instead of xterm's tail geometry. The 0.4.0 release gate caught the
  remaining xterm assumptions; the app itself is unchanged.

## [0.4.0] - 2026-12-01

### Changed

- The terminal is the native `TerminalView` everywhere: the xterm.js WebView,
  its JavaScript bridge and the `terminal_native` flag are gone. Colours,
  scrollback, selection, copy and the editable prompt now have one
  implementation instead of two (#50).

### Removed

- The Gradle-free sample apps and their vendored `termux-apkbuild` pipeline.
  The samples moved to
  [`android-accessible-terminal`](https://github.com/MBanucu/android-accessible-terminal)
  with the view; the xterm comparison sample is gone with the fallback.

## [0.3.0] - 2026-12-01

### Added

- The interactive terminal page is drawn by the native `TerminalView` from
  [`android-accessible-terminal`](https://github.com/MBanucu/android-accessible-terminal)
  instead of a `WebView`: TalkBack gets one node per drawn row, an editable
  prompt, selection with copy and copy-all, and touch scrollback (#41, #48, #50).
- The install, check and log pages use the terminal's read-only mode: they
  publish rows, follow output unless you scroll away and offer copy, without
  opening a keyboard (#42).

### Changed

- The native surface is the default for the interactive opencode page.
  `terminal_native=false` still selects xterm.js until the fallback is removed
  (#50).

### Deprecated

- The xterm.js fallback is deprecated. It stays selectable through this release
  and is removed once the native page has been the default for two consecutive
  releases and at least 30 days (#50).

### Fixed

- A command's result returns to the page that started it, instead of whichever
  terminal page was opened last (#49).

## [0.2.0] - 2026-11-19

### Added

- Every confirmed action opens a full-screen terminal page that streams
  Termux's output, with **Copy output** and **Cancel** in the footer.
- **Check setup** gets its own page and reports the installed version through
  that terminal instead of printing into the start screen.
- Install and uninstall keep their consent screens, then hand the command to
  the terminal page, so the decisions stay short and the output gets the screen.
- The terminal is rendered by xterm.js, so Termux's colours and progress bars
  survive; its newest line always stays inside the visible area.

### Changed

- The project is licensed GPL-3.0-or-later (`603d836`).

### Fixed

- The published APK is signed and installs on Android 15; 0.1.0 shipped
  unsigned and could not be installed at all.

## [0.1.0] - 2026-11-19

### Added

- One-tap installer: it detects Termux, names the repository that will be
  added, shows the download budget and installs opencode after consent, then
  reports the installed version.
- When Termux refuses the command, the app copies the
  `allow-external-apps=true` line that unblocks it.
- No INTERNET permission: Termux performs the download the app describes.
- CI builds a debug-signed APK for testing and proves the release build is
  reproducible by comparing two runs byte for byte.

[Unreleased]: https://github.com/MBanucu/opencode-termux-setup/compare/v0.6.3...HEAD
[0.6.3]: https://github.com/MBanucu/opencode-termux-setup/compare/v0.6.2...v0.6.3
[0.6.2]: https://github.com/MBanucu/opencode-termux-setup/compare/v0.6.1...v0.6.2
[0.6.1]: https://github.com/MBanucu/opencode-termux-setup/compare/v0.6.0...v0.6.1
[0.6.0]: https://github.com/MBanucu/opencode-termux-setup/compare/v0.5.3...v0.6.0
[0.5.3]: https://github.com/MBanucu/opencode-termux-setup/compare/v0.5.2...v0.5.3
[0.5.2]: https://github.com/MBanucu/opencode-termux-setup/compare/v0.5.1...v0.5.2
[0.5.1]: https://github.com/MBanucu/opencode-termux-setup/compare/v0.5.0...v0.5.1
[0.5.0]: https://github.com/MBanucu/opencode-termux-setup/compare/v0.4.1...v0.5.0
[0.4.1]: https://github.com/MBanucu/opencode-termux-setup/compare/v0.4.0...v0.4.1
[0.4.0]: https://github.com/MBanucu/opencode-termux-setup/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/MBanucu/opencode-termux-setup/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/MBanucu/opencode-termux-setup/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/MBanucu/opencode-termux-setup/releases/tag/v0.1.0
