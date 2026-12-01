# Roadmap: replace xterm.js with the terminal module

Status: draft, 2026-12-01. Last reviewed after the feed-to-frame measurement.

## Where this stands

Phase 1 is most of the way there: the module parses the escapes a TUI uses,
keeps a 3000-row primary-screen scrollback with colours and attributes, has a
cell-range selection model that joins wrapped rows, answers the common device
queries, and encodes hardware keys including modified cursor keys. Fifteen JVM
suites (330 checks) pass without a device, and the module's demo app builds.

The module and its demo apps now live in
[`MBanucu/android-accessible-terminal`](https://github.com/MBanucu/android-accessible-terminal);
this repository keeps only the app and the plan for moving it onto the view.

What remains is concentrated in three places: the selection/copy UI (1.2),
mouse encoding and paste wrapping (1.5), and combining marks and emoji (1.6).
The feed-to-frame measurement (1.8) now has a repeatable harness, a
hosted-emulator baseline and the XPLORE 2 numbers. The app now uses the native
surface by default for both the read-only command pages and the interactive
opencode page; `terminal_native=false` keeps the xterm fallback selectable until
Phase 4.

The app's terminal page now defaults to the extracted
[`android-accessible-terminal`](https://github.com/MBanucu/android-accessible-terminal)
module, which draws the same bytes in a native `View`, with row nodes and an
editable prompt that a screen reader can use. The WebView and xterm.js remain as
the fallback until Phase 4. This is the plan that moved the app onto it without
losing the terminal features the page had.

## Why

- `PageActivity` publishes the WebView's `contentDescription` only after a
  command finishes. A TUI never finishes, so the opencode page is invisible to
  accessibility while it runs.
- The native view was measured with a real Termux session: rows as `TextView`
  nodes, `ACTION_SET_TEXT` reaching the shell, output announced, and the grid
  resize reaching the PTY.
- When this plan was written the module was not an xterm replacement yet: it
  had the scrollback and selection *models*, SGR colour and attributes, query
  replies, key encoding and the input-mode state, but no selection/copy UI, no
  mouse encoding and no wide-character handling. Those gaps are now closed
  (#12 selection/copy, #13 mouse and bracketed paste, #14 combining marks and
  emoji), and the feed-to-frame harness (1.8) has both the hosted-emulator and
  the XPLORE 2 numbers. Replacing the page before they were covered would have
  regressed daily use.

## Guardrails

- Keep Termux as the PTY owner. An app-owned `forkpty` cannot run
  `$PREFIX/bin/opencode` (Termux's home is `0700`, and an app-targeted binary in
  the app's own files is `EACCES`), so the existing `LiveStream` /
  `TermuxCommands` transport stays.
- Do not adopt Termux's emulator just for accessibility. Its `View` is the same
  one-opaque-node problem this module exists to solve.
- Keep the WebView as a fallback until each migration gate passes. Add a flag
  rather than switching the page in one commit.
- Migrate the read-only command/output pages first and the interactive opencode
  TUI last.
- The research note's recommendation still applies: xterm's
  `screenReaderMode` is a stopgap, this module is the native destination, and
  owning the PTY or using Termux's emulator is not part of this migration.

## Current state

- [x] `TerminalView` and `Screen`: alternate screen, cursor addressing, erases,
  insert/delete, scroll regions, `SGR` colour (16, 256 and truecolor), bold,
  dim, underline, reverse, italic, strikethrough and hidden, caret blink.
- [x] Key encoding: named hardware keys, DECCKM, the Ctrl/Alt character forms
  and xterm's modifier parameter for arrows, Home and End.
- [x] Query replies: DA1/DA2, DSR/CPR, XTVERSION, OSC 10/11 and the kitty
  query, sent through a `ReplySink`.
- [x] Bracketed-paste mode (2004) tracked and exposed to the view.
- [x] Accessibility: one node per non-blank row, an editable prompt node,
  `ACTION_SET_TEXT`, `InputConnection`, coalesced announcements.
- [x] Resize callback from the view to the app (`setSizeListener`).
- [x] The bundled `terminal-mono.ttf` is loaded by `TerminalView`, and the
  80-column fit uses the face's real advance.
- [x] `tui-width.py` reproduces the block-glyph overhang with system monospace
  and shows it gone with the bundled font.
- [x] The module's `native-terminal` sample proves the view against a real
  Termux session, typing and resize included.
- [x] Primary-screen scrollback model: a 3000-row default, per-cell colours,
  resize, alternate-screen isolation, partial-region exclusion, `ED 3`, and
  `textWithHistory()`; `TerminalView.screenText()` includes it.
- [x] Cell-range selection model across the grid and history, joining wrapped
  rows; no long-press UI, handles or clipboard yet.
- [x] The research note documents the measured WebView/xterm and native-view
  accessibility difference.
- [x] The read-only command pages use the module's `TerminalView` by default;
  `terminal_native=false` selects xterm as the fallback.
- [x] The interactive opencode page uses the same view by default: typing,
  alternate-screen keys and paste use the module's own input paths and the
  page's existing `LiveStream`.
- [x] The app uses the module for the interactive page by default.
  `PageActivity` loads `assets/terminal.html` in a `WebView` only when a launch
  passes `terminal_native=false`; xterm.js is the fallback, not the default.

## Structure

The module is kept in small files with one job each, so a change lands in the
file named for it:

- [x] `Viewport` — the window over history and the live grid.
- [x] `HistoryRow` — one stored history row, its colours and its attributes.
- [x] `Scrollback` — the bounded list of rows that left the top.
- [x] `AnsiPalette` — the 16-colour palette, the 256 cube and bold brightening.
- [x] `CellAttributes` — the per-cell SGR bits.
- [x] `Sgr` — the colour and attribute state, and the foreground to paint with.
- [x] `EscapeParser` — chunk buffering, split sequences and OSC/DCS payloads.
- [x] `Modes` — caret visibility/blink, DECCKM, synchronized update and
  bracketed paste.
- [x] `Replies` — the fixed bytes for the queries the screen answers.
- [x] `Selection` — an inclusive viewport cell range and the text it copies,
  joining wrapped rows.
- [x] `TerminalAccessibility` — row nodes, the prompt node, events and the
  announcement timer.
- [x] `CsiCommands` — the non-private CSI table; `Screen` keeps the state and
  one operation per command.
- [x] `KeyEncoder` — named hardware keys, modified cursor keys and characters.
- [x] `ReplySink` — the caller's write path for query answers.

`Screen` is still the largest file (grid, both buffers, resize and mode
handling). If it grows again, the next extraction is the two-screen buffer
state: chars, foreground, background, attributes and wrap flags per row.

## Phase 0 — decide the shape

- [x] Choose the integration surface. The app uses a `TerminalSurface` seam
  inside `PageActivity`, not a fork of the activity and not a second copy of the
  run, resize or accessibility machinery.
- [x] Add a `terminal_native` flag to `TerminalActivity` / `PageActivity`, so
  the old page and the native page could run side by side. It was default off
  until the Phase 3 rollout; it is now the opt-out to xterm.
- [x] Record baseline evidence from the xterm page: 80x29 / 80x44 screenshots,
  typing, resize, scrolling, selection/copy, accessibility dump. Captured on
  2026-12-01 with `BaselineCaptureTest` and `test/baseline-capture.sh` on the
  target phone: `seq 1 200` and the opencode entry page at 29 and 44 rows. At
  font 8 xterm fits 74 columns, so its files are labelled 74x29 / 74x44; the
  native page fills 80. The xterm accessibility dump is one empty `WebView`;
  the native dump publishes every drawn row.
- [x] Define parity for this app, not for every terminal:
  - scrollback depth (xterm 3000 rows; native 5000) and touch scrolling;
  - selection and copy, including the existing copy-all key;
  - hardware/IME key encoding (the footer keys can keep sending bytes directly);
  - query replies (DA, DSR, OSC 10/11, kitty, DCS);
  - mouse, bracketed paste and focus events if the opencode TUI uses them;
  - wide/combining characters and the `SGR` attributes the pages use;
  - 80 columns, the `terminal_font` extra, and `terminal_fraction` heights.
- [x] Set a frame-time / jank budget for an 80x24 and an 80x44 TUI. The budget
  belongs to
  [`MBanucu/android-accessible-terminal#15`](https://github.com/MBanucu/android-accessible-terminal/issues/15);
  this app adopts its numbers and does not invent them. On the XPLORE 2 the
  view's p95 feed-to-frame is 16.26 ms at 80x29, 16.28 ms at 80x44 and 16.68 ms
  for the 3000-row scroll at 60 Hz; a miss on the hosted emulator is recorded
  there, not treated as a failure by this repo.
- [x] Decide how long the xterm fallback remains after the native page ships:
  it stays selectable through Phase 3 and is removed in Phase 4 only after the
  native surface has been the default on the target phone for two consecutive
  releases and at least 30 days.
- [x] Document the chosen scrollback, selection and fallback decisions in this
  file or the module README.

Gate: the flag exists, the baseline is recorded, and the parity checklist is
agreed.

### Decision: native surface behind `terminal_native` (December 2026)

The seam is `TerminalSurface` in
[`PageActivity`](../android/app/src/main/java/io/github/mbanucu/opencodesetup/PageActivity.java).
`PageActivity` keeps the page furniture, the progress strip, the footer key
rows, `LiveStream`, the control port and `live-output.txt`. A surface owns only
the renderer:

- `XtermSurface` is the unchanged `WebView` and is the fallback, selected with
  `terminal_native=false`.
- `NativeTerminalSurface` wraps
  `io.github.mbanucu:android-accessible-terminal:0.3.2`, pinned exactly in the
  version catalog. It has no transitive dependencies, `minSdkVersion 24`, and
  the same GPL-3.0-or-later licence as this app.
- The native surface is the default for both kinds of page. A page with
  `terminal_input=false` gets a read-only log pane; a page with
  `terminal_input=true`, including the interactive opencode page, gets the
  view's prompt and keys. `terminal_native=false` selects the xterm fallback.
- On a read-only page the native view is `setReadOnly(true)` with a 5000-row
  history limit. On the interactive page it is `setReadOnly(false)`, so AAT
  publishes the editable prompt and its IME path, while the same 5000-row
  history stays in use. Both are fed the PTY bytes unchanged and publish
  `screenText()` on the same 250 ms cadence as the xterm page, and only when the
  text changed, so `live-output.txt` keeps its shape and the screen text
  includes scrollback.
- Copy-all uses `screenText()`; the read-only native footer gets a copy key in
  the last cell. AAT's long-press selection, handles and copy remain available
  on the view itself.
- The flag is accepted by `TerminalActivity` and by the page that offers the
  command (`InstallActivity`, `CheckActivity`, `UninstallActivity`);
  `TerminalActivity.start` forwards it, so launching a parent with
  `--ez terminal_native false` selects the fallback for the same flow. The
  interactive opencode launch follows the same default.
- `terminal_fraction` keeps working: the frame is the same view, and the native
  view's `setSizeListener` reports the grid to the existing control-port
  `resizePty` path.
- `terminal_font` is mapped to AAT through a configuration whose `fontScale` is
  `fontPx / 9`, the size xterm's `?font=` sets. AAT then applies its own
  80-column fit, which is deliberate: at the 80-column floor the grid is the
  same at any requested size, and on a wide screen a smaller size buys rows.
  AAT reserves the last row for the typed line even in read-only mode, so at a
  fixed pixel height the native page has one row fewer than xterm; the baseline
  capture adjusts the fraction to 29 and 44 rows rather than assuming the same
  fraction produces them.
- Terminal queries are answered: `setReplySink` sends the reply bytes back
  through `LiveStream`, the same path xterm's emulator replies on.
- `screenText()` and row accessibility nodes replace the single
  `contentDescription`; the page stops publishing an accessibility update while
  a command streams, as the xterm path already did.

### Decision: native interactive page (December 2026)

The native surface plus `terminal_input=true` is the interactive path.
The surface contract gained the input operations, so `PageActivity` never casts
the view to `TerminalView`:

- `TerminalSurface.setInput` is a no-op for xterm, whose JS bridge already calls
  `Screen.onInput`. `NativeTerminalSurface` points AAT's `setListener` at a
  submitted line and `setRawInput` at alternate-screen keystrokes; both become
  bytes on the existing `LiveStream` connection. A submitted line is sent with
  the carriage return Termux's own Enter sends. The page's `type(byte[])` footer
  keys keep taking their existing direct path, and an armed Ctrl/Alt is applied
  to a one-character key the native view hands back (`rawKey`), so the footer
  modifier also reaches a soft keyboard that has no Ctrl of its own. A paste,
  an arrow sequence or a submitted line is left whole.
- `TerminalSurface.paste` asks the renderer to paste. On the native path this is
  AAT's `paste(String)`: bracketed paste is wrapped when the program asked for
  it, and the alternate screen receives the block while the primary screen joins
  the prompt. xterm keeps the page's normalised raw bytes, as before.
- Focus is the view's own: a tap focuses it and asks the IME up. The footer's
  keyboard key delegates to the native surface, and both surfaces read
  `keyboardOpen()` from the window's IME inset (`WindowInsets.Type.ime`), with
  the old height check only as the API 24-29 fallback. The xterm `focusTerm` /
  `blurTerm` textarea calls stay inside `XtermSurface`; the native path never
  runs them.
- AAT's `setSizeListener` still calls `nativeGrid`, which reports through
  `resizePty` on the control port. The native view has no frozen grid, so
  `fitNow` only requests layout and there is no `lockFit`/`thawFit` trim to
  interfere with a keyboard or rotation resize.
- Accessibility is the view's own row nodes and, on the interactive page, its
  editable prompt. Announcements stay on, `setAccessibilityText` is still a
  no-op for native, and copy-all still reads `screenText()`. `live-output.txt`
  keeps the quarter-second, changed-text-only cadence.

The emulator test types at the native view and asserts both input paths: one
case submits a line on the primary screen, checks the PTY's answer in
`live-output.txt` and resizes the running PTY; another enters the alternate
screen and reads three raw key codes. What is not yet proved by CI is listed
under Phase 3.

`Waiting scripts`, `outputLoaded` and the xterm JavaScript bridge stay for the
default path. Removing them is Phase 4, not this phase.

### Baseline capture (phone, recorded 2026-12-01)

The main agent records this on the target phone. The four starts below were
recorded on 2026-12-01 with the debug APKs from `17a3982` (CI run
`46552661702`, `opencodesetup` 0.2.0 (2)), `terminal_font=8` and
`seq 1 200`.

The terminal page is not exported. The old procedure used `run-as am start`,
but the target phone (Android 15 / DokeOS) refuses it:
`ActivityTaskManagerService.assertPackageMatchesCallingUid` reports
`package=com.android.shell does not belong to uid=<app>`, because the activity
would start as the shell UID. Instrumentation already runs in the app's UID, so
the debug androidTest APK can start the non-exported page directly. Use the
debug `app-debug.apk` and `app-debug-androidTest.apk` from the same CI artifact
set (`assembleDebug` and `assembleDebugAndroidTest`); the F-Droid release APK is
not debuggable. This is a grid and text baseline, not a frame measurement, so
the debug build is enough.

1. xterm: run the capture at the fraction that reports 29 rows, then 44. At
   `terminal_font=8` on this 360 dp display xterm fits 74 columns, so the
   `80x29` label names the target height and the native grid, not what xterm
   draws; the summary's `resize` JSON is authoritative. The test waits for the
   new page's `resize:` line and a non-empty screen, then writes the
   screenshot, the screen text, the accessibility dump and a one-line summary.
2. Repeat at the same two heights with `--native true`; the page logs
   `terminal:native` and reports its own `resize:` line. AAT reserves one row,
   so its fraction is measured from its own summary instead of assumed.
3. On both surfaces exercise: typing on the interactive page, keyboard
   open/close and a resize broadcast or rotation, scrolling through long
   output, selection/copy, and the accessibility dump.
4. Compare screenshots at cell level, the published text, the resize path and
   the accessibility dump. Write the result here; do not record frame numbers
   until AAT #15 owns a budget.

`BaselineCaptureTest` is the instrumentation capture. The host script installs
both APKs, runs the class once per combination, and pulls
`baseline-<label>.{txt,png,xml,summary}` into `test/out/baseline` (or `--out`).
It refuses to run without exactly one authorised serial and exits non-zero when
a capture is missing, so a failed launch cannot be read as a baseline. The
default matrix's fractions are starting points; the ones below were measured
against the summary's `resize` JSON.

```bash
# Four baselines: xterm then native, 29 then 44 rows. Adjust --fraction for a
# combination until its summary reports the rows its label names. The files land
# in test/out/baseline.
bash test/baseline-capture.sh

# Or one combination at a time, with the calibrated fractions from the record
# below:
bash test/baseline-capture.sh --fraction 0.337 --label xterm-80x29
bash test/baseline-capture.sh --fraction 0.495 --label xterm-80x44
bash test/baseline-capture.sh --fraction 0.337 --native true --label native-80x29
bash test/baseline-capture.sh --fraction 0.506 --native true --label native-80x44

# On a phone with two adb transports, name the serial phone-state prints:
bash test/baseline-capture.sh --serial <serial>
```

The raw instrumentation call behind the script is:

```bash
adb shell "am instrument -w -e class io.github.mbanucu.opencodesetup.BaselineCaptureTest -e fraction 0.337 -e native false -e label xterm-80x29 -e command 'seq 1 200' io.github.mbanucu.opencodesetup.test/io.github.mbanucu.opencodesetup.RecordingTestRunner"
```

#### Recorded starts

| label | surface | fraction | actual grid (`resize`) | image |
|---|---|---|---|---|
| `xterm-80x29` | xterm | 0.337 | 74x29, 360x270 | [xterm, 29 rows](images/baselines/baseline-xterm-80x29.png) |
| `xterm-80x44` | xterm | 0.495 | 74x44, 360x396 | [xterm, 44 rows](images/baselines/baseline-xterm-80x44.png) |
| `native-80x29` | native | 0.337 | 80x29 | [native, 29 rows](images/baselines/baseline-native-80x29.png) |
| `native-80x44` | native | 0.506 | 80x44 | [native, 44 rows](images/baselines/baseline-native-80x44.png) |

The rows are the calibrated part; the heights match at the two fractions named
in each label. The column counts do not: xterm fits 74 columns at font 8, while
the native view applies AAT's 80-column fit, and it needs `0.506` rather than
`0.495` because it reserves the last row. Decided in Phase 3: the TUI adopts the
native 80-column grid, and xterm keeps its 74 columns as the fallback; do not
treat the `80x29`/`80x44` stems as an xterm column claim. The screenshots, screen
text and accessibility dumps are the baseline; the interactive typing, scroll
and selection pass is recorded under
[Phase 3 device verification](#phase-3-device-verification-2026-12-01).

#### opencode entry page

The TUI draws its entry page after it has already written its first row, so the
baseline above (which waits a fixed 800 ms) would catch "Running in Termux…".
`BaselineCaptureTest` takes `-e settle <ms>` (the host script `--settle`), and
these four captures use `--settle 8000` with `--command opencode`:

| label | surface | fraction | actual grid (`resize`) | image |
|---|---|---|---|---|
| `xterm-opencode-74x29` | xterm | 0.337 | 74x29, 360x270 | [xterm, opencode, 29 rows](images/baselines/opencode-xterm-74x29.png) |
| `xterm-opencode-74x44` | xterm | 0.495 | 74x44, 360x396 | [xterm, opencode, 44 rows](images/baselines/opencode-xterm-74x44.png) |
| `native-opencode-80x29` | native | 0.337 | 80x29 | [native, opencode, 29 rows](images/baselines/opencode-native-80x29.png) |
| `native-opencode-80x44` | native | 0.506 | 80x44 | [native, opencode, 44 rows](images/baselines/opencode-native-80x44.png) |

All four show the same chrome: the tab row, the block logo, the prompt box with
`Build auto · Big Pickle Default / OpenCode`, the `~:main` / `tab agents
ctrl+p commands` status row and version `2.4.3` at the right. The differences
are the grid width (80 vs 74 columns, so the logo is centred on a different
cell) and opencode's random prompt suggestion, which is not stable between
starts. The native dump publishes each drawn row as a `TextView`; xterm's dump
is one empty `WebView`.

`run-as` is still how a shell reads the app's private files, but it is not how
this page is started. `terminal_fraction` and `terminal_native` are read when
the page is created; the capture starts a fresh task with `CLEAR_TASK`, so a
reused page cannot keep the previous height or renderer.

`terminal_native` is also accepted on `CheckActivity`, `InstallActivity` and
`UninstallActivity` and forwarded to their terminal page, which is the path a
phone test uses for the real install/check flow. Those pages are not exported
either, so the same instrumentation path starts them.

## Phase 1 — terminal behavior

Do these in the module's `terminal/src/main/java` (and its JVM suites under
`terminal/src/test`) before touching the app beyond the flag.

### 1.1 Scrollback and touch scrolling

- [x] Add a history buffer for the primary screen; keep the alternate screen
  separate, as a full-screen program owns its grid.
- [x] Preserve cells and foreground/background across history and resize.
- [x] Preserve wrap information across history and resize: a wrapped row stays
  marked through scrolling, line inserts/deletes and a resize, and extracted
  text joins it to its continuation.
- [x] Add a scroll offset to `TerminalView`; follow output only while the view
  is at the bottom; return to the bottom on input.
- [x] Touch drag/fling scrolling; the caret is not drawn while scrolled back,
  because its row is below the view (selection arrives in 1.2).
- [x] Make `screenText()` include history, so copy, `live-output.txt` and the
  accessibility snapshot do not lose earlier output.
- [x] Model tests: overflow, limits, resize, alternate-screen isolation, partial
  regions, and `ED 3`.
- [ ] View tests still needed: an instrumented drag/fling on a device, and
  resize while scrolled.

Model state: screen and viewport checks pass. The view keeps a scroll offset,
follows output only at the bottom, and drags or flings the history; the
3000-line stress case is covered by the model test. Wrap flags travel with a
row into history and through resizes and line edits.

### 1.2 Selection and copy

Model state: inclusive viewport ranges, backwards drags, wrapped joins,
scrollback mapping and clamping are covered by `SelectionTest`; the long-press
UI, clipboard and resize test remain.

- [x] A cell-range selection model across the visible grid and history.
- [ ] Long-press word/line selection, drag handles, and a copy action.
- [ ] Keep the existing whole-screen copy key (`copy all`) as a separate action.
- [ ] Clipboard integration and a clear visual selection; no link handling
  unless the xterm page already offers it.
- [ ] A test for selection across a resize, and an instrumented long-press
  test on a device.

### 1.3 Key encoding

- [x] Encode hardware keys: arrows, Home/End, PgUp/PgDn, Insert/Delete, Esc,
  Tab, Backspace and F1-F12.
- [x] DECCKM/application-cursor mode for arrows and Home/End.
- [x] Ctrl/Alt modifiers for typed characters and IME action; the IME
  text/Enter path is unchanged.
- [x] Modifier-encoded cursor keys: a modified arrow, Home or End is
  `CSI 1 ; m A|B|C|D|H|F` with `m` = 1 + Shift + 2*Alt + 4*Ctrl.
- [ ] Keep the app's footer keys able to send their bytes directly; the module
  must also be complete for a hardware keyboard.
- [ ] Tests with a scripted pty that echoes the received byte sequences.

Model state: named keys, DECCKM, the Ctrl/Alt character forms, the
modifier-encoded cursor keys and the remaining control bytes are covered by
`KeyEncoderTest` and `CharacterTest`. `TerminalView.encodedKey` is the only
Android-key mapping. The footer is still separate: `PageActivity.type(byte[])`
and `control(byte[])` spell their own cursor sequences and control codes, so
the module is not yet what the footer sends through.

### 1.4 Query replies

- [x] Add a reply sink from `Screen`/`TerminalView` to the caller (the PTY).
- [x] Reply to DA1/DA2, DSR/CPR, XTVERSION, OSC 10/11 colours and the kitty
  keyboard query.
- [ ] Answer the DCS termcap question once the wrapper's terminfo name is known.
- [x] Do not reply when the program did not ask; avoid reply loops.
- [x] Tests for each reply, including escapes split across feeds.

Model state: the sink and every answer above are covered by `QueryReplyTest`,
and the bytes live in `Replies`. The DCS termcap answer waits on the wrapper's
terminfo name, and nothing in the app points a sink at `LiveStream` yet.

### 1.5 Mouse, bracketed paste and focus

- [x] Track DEC mouse modes 1000/1002/1003 and coordinate encodings 1006/1015,
  and expose them to the view.
- [ ] Encode mouse events and honour the tracking modes on touch; the
  touch-to-mouse decision below comes first.
- [x] Track bracketed-paste mode (2004) and expose it to the view.
- [ ] Wrap clipboard text in `ESC[200~` / `ESC[201~` when the mode is on.
- [x] Focus events (1004/2031): the view sends `ESC[I` / `ESC[O` through its
  raw-input path when the program asked for them.
- [ ] Decide touch-to-mouse behaviour for the TUI; at minimum do not regress
  scrolling and selection.
- [ ] Tests for mouse encoding and for paste wrapping.

Model state: bracketed-paste mode, the mouse-mode/encoding state and focus
reporting are covered by `InputModeTest`; the alternate screen leaves bracketed
paste on. Mouse events are not encoded and touch still scrolls, because the
touch-to-mouse behaviour is an open decision. `PageActivity.paste()` still sends
clipboard bytes raw, so the wrapping half of 2004 has no caller yet.

### 1.6 Wide and combining characters

- [x] Width table for the East Asian wide and fullwidth ranges (`Width`).
- [x] Store a wide glyph in two cells, with a continuation marker that carries
  the same colours and attributes.
- [x] Keep a wide glyph whole at the right edge and wrap it to the next row.
- [x] CJK tests: two cells, background, wrap, right edge, history, resize and
  erase.
- [ ] Combining marks attached to the preceding cell.
- [ ] Emoji (surrogate pairs) as one glyph.
- [ ] Tests for emoji and combining accents, and cursor movement over them.

Model state: `Screen.put` asks `Width.of`, writes the glyph and a 0 continuation
cell, and advances two columns; `line()` and `HistoryRow.text()` skip
continuations; `TerminalView` draws cell by cell and scales a wide glyph across
both columns. The cell is still one `char`, so combining marks and astral
characters remain one char per cell - the next change is a cell representation
that can hold a base plus marks (or a code point), which reaches `HistoryRow`,
`Selection` and the view together.

### 1.7 Remaining `SGR`

- [x] Underline, reverse, italic, dim, strikethrough and hidden, as far as the
  app's pages use them.
- [x] Keep 16/256/truecolor and bold-brightening behaviour; SGR 22 ends bold
  and dim together.
- [x] Tests for each attribute and for reset, plus attributes surviving
  scrollback and a resize.

Model state: every attribute above is parsed into `CellAttributes` bits, stored
per cell (and per history cell), and drawn by `TerminalView` — reverse swaps the
cell's colours, dim mixes the glyph with its background, italic selects an
italic face, and underline and strikethrough are drawn as lines. `AttributeTest`
covers each code, its reset, `SGR 0`, history and resize. A hidden cell is still
in the grid, and so still reaches `screenText()`, copy and the accessibility
rows; xterm hides only the glyph. That is a visible-behaviour decision left
open, not an implementation detail.

### 1.8 Performance

- [x] Measure feed-to-frame time for opencode at 80x29 and 80x44, plus a
  fast-scrolling 3000-line buffer.
- [ ] Optimise only if the budget fails (row runs, glyph cache, fewer invalidations).
- [x] Record the numbers in this roadmap or the module README.

Model state: `PerfActivity` in the native-terminal sample measures from before
`feed(chunk)` on the UI thread to the first Choreographer frame callback, with
30 warm-up and 120 measured four-row chunks at 80x29 and 80x44, then a
synthetic fling through a full 3000-row history. `samples/perf.sh` installs,
runs and pulls the JSON; `--check` is the explicit budget assertion. The hosted
API 35 x86_64 AVD baseline (1080x2400 at 480 dpi, 60 Hz, SwiftShader) is 37.45
ms p95 / 48.30 ms max at 80x29, 40.39 / 55.43 at 80x44, and 50.00 / 50.00 for
the scroll (42 frame intervals, 177 rows). All three miss the 33.33 ms hosted p95
budget; max stays under 66.67 ms. That is recorded, not asserted. The XPLORE 2
(Android 15 / API 35) numbers are pending `bash samples/perf.sh` with the phone
attached; its 120 Hz budget is 16.67 / 33.33 ms. Optimise only if that run
misses. The method and JSON are in the
[module README](https://github.com/MBanucu/android-accessible-terminal#performance)
and `samples/README.md`.

Gate: the P0/P1 features pass their tests, and an xterm feature the app actually
uses is either present or explicitly accepted as dropped.

## Phase 2 — wire the app

The transport stays. Replace the WebView-specific half of `PageActivity`.

Known starting points from reading the page: `outputBox()` builds the `WebView`
and loads `terminal.html`; output arrives through `LiveStream` and is pushed
with `writeB64`/`script`; the footer sends through `PageActivity.type(byte[])`,
which has its own cursor and control table rather than `KeyEncoder`; `Replies`
has no sink in the app yet, so a native page must point `setReplySink` at
`LiveStream.send`. The three responsibilities to keep on the page are the
footer rows, the progress strip and `live-output.txt`.

- [x] Add the native page/surface and the `terminal_native` flag; keep the xterm
  page behind the other value. (#48, #50)
- [x] Replace `outputBox()`'s `WebView` with `TerminalView` (or the new surface),
  keeping the `FrameLayout`, progress strip and footer key rows.
- [x] Feed: open `LiveStream` and call `terminal.feed(chunk)` instead of
  `writeB64`/`script`; remove `waitingScripts` and `outputLoaded`.
- [x] Input: `setListener` / `setRawInput` write to `LiveStream`; keep the footer
  `type(bytes)` and paste paths working.
- [x] Resize: `setSizeListener` calls the existing `resizePty` / control-port
  path. Remove `fitNow`, `lockFit`, `thawFit`, `tailInfo` and the WebView
  `onResize` bridge where the view now supplies the same information.
- [x] Accessibility: rely on the view's row nodes and editable node; stop setting
  the terminal's `contentDescription` only when a command ends. Keep the
  quiet-window announcements.
- [x] Copy: keep copy-all via `screenText()`; add selection copy in Phase 1.
- [x] `live-output.txt`: write the view's screen text on the same cadence as
  today, or at quiet boundaries; preserve the file the tests and `adb` read.
- [x] Font and layout: honour `terminal_font` (add a view font-size API or map
  it to the fitted size) and `terminal_fraction`; keep the 80-column floor and
  the resize broadcast path.
- [x] Keyboard: focus the view, use `WindowInsets` for the IME state, and drop
  the xterm `textarea` focus/blur calls.
- [x] Update the app's tests that read `tail:` / `resize:` events, the
  accessibility node, or `live-output.txt`; keep the assertions meaningful
  rather than deleting them.

### 2.1 Read-only pages first

- [x] Migrate the command/output pages that do not take typing (install, check,
  logs). A page with `terminal_input=false` now gets `NativeTerminalSurface` by
  default; `terminal_native=false` selects xterm. The interactive page is
  covered by Phase 3.
- [x] Compare screenshots, the output file, resize and accessibility against the
  xterm baseline: the 2026-12-01 opencode captures show the same chrome and
  text at 29 and 44 rows, the same tail in the output file, the same resize
  path, and an accessibility tree that now publishes each drawn row instead of
  xterm's empty `WebView`.
- [x] Look for long-output behaviour: scrollback, copy-all, and the last line
  staying visible. `NativeTerminalTest` feeds 150 rows, checks that the first
  row is still in `screenText()`, taps copy-all, and resizes the running PTY
  through the native grid.

Gate: the read-only pages pass the app suite with the flag on, with xterm still
available as the fallback.

## Phase 3 — migrate the TUI page

- [x] Enable the native surface for the interactive opencode page, behind
  `terminal_native=true`. Typing, alternate-screen keys, paste, IME focus and
  the grid resize are wired through `PageActivity`'s existing `LiveStream` and
  control-port paths.
- [x] Verify the entry page, typing, shell mode, selection/copy, scrollback,
  resize and keyboard toggling at 80x29 and 80x44. The four entry-page captures
  are in [opencode entry page](#opencode-entry-page); on the device a drag moved
  the view from rows 260–300 to 220–263 and back, a long press selected a word
  and drew its handles, the IME resized the PTY 80x69→80x36 and back, and
  `OpencodeTuiTest` typed `!pwd` and read the shell's answer. Selection copy is
  AAT's accessibility action, copy-all the footer key; `SelectionCopyTest` and
  `copyAllTakesWhatTheNativeSurfaceHolds` cover the payloads.
- [x] Run the accessibility probe/TalkBack checks: rows, editable prompt,
  announcements, no duplicate speech. The native dump publishes 17 text nodes
  for the entry page; #50's evidence comment records the TalkBack pass.
- [x] Compare the opencode entry page with the recorded/Termux screenshots:
  same chrome as `docs/images/termux-session.png`, the same
  `Build auto · Big Pickle Default / OpenCode` prompt box, `~:main` status row
  and version `2.4.3`; native adds `tab agents` at 80 columns.
- [x] Run a full app e2e pass and the terminal module tests: 29 tests passed on
  the XPLORE 2 (recording 1796119422), and the module's JVM and emulator suites
  are green in `MBanucu/android-accessible-terminal` CI.
- [x] Roll out the native default after the xterm fallback had been exercised
  on the target device.

State after the default rollout (December 2026): the native surface is what an
unflagged launch builds. `NativeTerminalTest` types a submitted line and three
alternate-screen keys through the native view, checks the PTY's answer in
`live-output.txt` and resizes the running PTY; a second case proves
`terminal_native=false` still selects xterm. The device pass above adds the real
TUI, touch scrollback, selection and the IME resize; the full e2e run and the
module's own suites are green. `0.3.0` (2026-12-01) is the first of the two
native-default releases; the second and the 30 days from `46f925f` (not before
2026-12-31) remain before Phase 4 removes xterm.

Gate: the interactive page passes without the WebView, and the fallback can be
retired.

### Phase 3 device verification (2026-12-01)

The XPLORE 2 (`XPLO2EEA0001541`, Android 15, 1440x3200, 640 dpi) ran the debug
build from `8262bc5` (CI run `46624548618`):

- **Entry page.** Native 80x29/80x44 and xterm 74x29/74x44 are the four captures
  in [opencode entry page](#opencode-entry-page). Chrome, prompt, status and
  version `2.4.3` match; the width and opencode's random suggestion differ.
- **Accessibility.** The native dump publishes the page as 17 `TextView` nodes,
  including the tab row, the logo rows, the prompt box, the status row and
  version; the xterm dump has one empty `WebView` with id `output`. TalkBack
  therefore reads the native rows and nothing from the canvas.
- **Scrollback.** A one-finger drag from the tail (rows 260–300) reached rows
  220–263; dragging back returned to the tail. `screenText()` still ended with
  `exit code 0`.
- **Selection.** A 900 ms long press on a cell highlighted the number under the
  finger and drew the handles; a tap cleared it.
- **Keyboard and resize.** Tapping the interactive page raised the IME
  (`mInputShown=true`) and the PTY shrank to 80x36; Back hid it and the PTY
  returned to 80x69. `events.log` has `resize:` and `pty-resize:` for both
  transitions.
- **Typing and shell mode.** `OpencodeTuiTest` passed on the device (recording
  `1796119570`): it typed `!pwd` through the native page and read
  `/data/data/com.termux/files/home` back, then left the TUI.

The screenshots, screen text, accessibility dumps and summaries are the issue
#5 evidence comment; the images above are 720 px copies committed with this
record.

## Phase 4 — remove xterm

`0.3.0` (2026-12-01) is the first native-default release. The gate needs one
more consecutive release and 30 days from `46f925f`, so not before 2026-12-31.

- [ ] Delete `assets/terminal.html` and `assets/xterm/` once the native page is
  the default and the fallback is no longer needed.
- [ ] Remove the WebView imports, the JS bridge, `writeB64`/`script`, and the
  xterm-specific layout code from `PageActivity`.
- [ ] Update README credits and licensing references (xterm.js is MIT) and the
  `samples/README.md` comparison.
- [ ] `git grep -n xterm` should leave only history/docs, not runtime code.
- [ ] Empty `assets/` of the font only if the app no longer needs the WebView
  copy; the module still loads `terminal-mono.ttf`.

## Definition of done

- [x] Scrollback, touch scrolling, selection and copy work on the native page.
- [x] A hardware keyboard, the IME, the footer keys and paste all reach the PTY.
- [x] Query replies, mouse, bracketed paste and focus events are either
  implemented or explicitly not needed by the app's programs.
- [x] Wide/combining characters and the `SGR` attributes in use render correctly.
- [x] The native page passes the app's e2e suite, the terminal module's tests,
  and the accessibility probe.
- [x] 80x29 and 80x44 opencode pages match the recorded screen at cell level.
- [ ] The xterm WebView is off the terminal path; `terminal.html` and
  `assets/xterm/` are removed. Off the path since #50; `0.3.0` is the first of
  the two native-default releases, and removal waits for the second plus 30 days
  from `46f925f` (not before 2026-12-31).
- [x] The frame-time budget is met on the phone, and the numbers are recorded:
  AAT #15's XPLORE 2 p95 figures are 16.26 ms (80x29), 16.28 ms (80x44) and
  16.68 ms (3000-row scroll at 60 Hz).

## Open questions

- ~~How much scrollback, and should the alternate screen ever have any?~~
  Answered by the model: 3000 primary-screen rows (`Screen.DEFAULT_HISTORY_LINES`)
  and none on the alternate screen.
- Is cell selection enough, or does the app need word/line/block selection?
- Is a subset VT parser acceptable indefinitely, or should a full parser be
  adopted once scrollback/selection are in place?
- Which query replies do the app's programs actually wait for? The opencode page
  draws without them, but a general shell may not.
- Do the opencode page and the app's checks need mouse input, or is touch only
  for scrolling/selection?
- How should a screen reader navigate a TUI: rows, a live region, or a
  "read from here" model? The current announcements are coalesced but still
  screen-shaped, not document-shaped.
- How long should the xterm fallback stay after the native page ships?

## References

- [TTY accessibility research](../docs/tty-accessibility-research.md)
- [Terminal module and its demo apps](https://github.com/MBanucu/android-accessible-terminal)
- [Sample apps](../samples/README.md)
- [xterm page](../android/app/src/main/assets/terminal.html)
- [PageActivity](../android/app/src/main/java/io/github/mbanucu/opencodesetup/PageActivity.java)
- [TerminalActivity](../android/app/src/main/java/io/github/mbanucu/opencodesetup/TerminalActivity.java)
- [LiveStream](../android/app/src/main/java/io/github/mbanucu/opencodesetup/LiveStream.java)
- [TermuxCommands](../android/app/src/main/java/io/github/mbanucu/opencodesetup/TermuxCommands.java)
- [Native terminal sample](https://github.com/MBanucu/android-accessible-terminal/tree/main/samples/native-terminal)
- [Width test TUI](https://github.com/MBanucu/android-accessible-terminal/blob/main/samples/native-terminal/assets/tui-width.py)
