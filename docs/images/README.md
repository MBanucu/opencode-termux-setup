# Images

The pictures the README shows, where they came from and how to make them again.
House rules: [MBanucu/phone-link-proxy#141](https://github.com/MBanucu/phone-link-proxy/issues/141).

| file | alt text | provenance |
|---|---|---|
| `termux-session.png` | An opencode session in Termux: the prompt "Write a haiku about a phone that codes", the agent's thought block, its answer — "Small screen starts to glow / Logic blooms beneath my thumbs / Phone writes its own code" — and the footer showing Big Pickle Default | screenstream 0.5.1, frame 0 of run `oc-run2`, 2026-11-30, Blackview XPLORE 2 (Android 15, DokeOS 4.2), opencode v2.4.2 from `$PREFIX/bin/opencode` (native aarch64, no proot). A new session, the prompt typed with `adb shell input text` (`%s` for spaces) and submitted with Enter; the thought block, the haiku and the stats line are the model's own reply. Two crops of that one frame (the exchange; the prompt box and the model footer) joined with an 8 px gap, cutting the tab bar with the neighbouring session names, the empty middle, the extra-keys row, the keyboard and the status bar. No account name, email, key or repository path is in the picture. 720x480, 95 KB. |

## Terminal baselines

The four starts from the roadmap's
[baseline capture](../terminal-module-roadmap.md#baseline-capture-phone-recorded-2026-12-01).
They are crops of `UiDevice.takeScreenshot()` on the Blackview XPLORE 2
(Android 15, DokeOS 4.2, 1440x3200, 640 dpi) on 2026-12-01, with
`opencodesetup` 0.2.0 (2) built from `17a3982` in CI run `46552661702`,
`terminal_font=8` and `seq 1 200`. Each original is 1440x3200; these copies keep
the page title and the terminal, drop the blank page below it, and are resized
to 720 px wide. No carrier name, SSID, account, key or repository path is in
frame.

| file | alt text | grid |
|---|---|---|
| `baselines/baseline-xterm-80x29.png` | The xterm terminal page at 74 columns by 29 rows, showing the end of `seq 1 200` and `exit code 0` | xterm, fraction 0.337, `resize:{"cols":74,"rows":29,...}` |
| `baselines/baseline-xterm-80x44.png` | The xterm terminal page at 74 columns by 44 rows, showing the end of `seq 1 200` and `exit code 0` | xterm, fraction 0.495, `resize:{"cols":74,"rows":44,...}` |
| `baselines/baseline-native-80x29.png` | The native terminal page at 80 columns by 29 rows, showing the end of `seq 1 200`, `exit code 0` and the copy control | native, fraction 0.337, `resize:{"cols":80,"rows":29,...}` |
| `baselines/baseline-native-80x44.png` | The native terminal page at 80 columns by 44 rows, showing the end of `seq 1 200`, `exit code 0` and the copy control | native, fraction 0.506, `resize:{"cols":80,"rows":44,...}` |

### opencode entry page

The four `opencode` captures from the roadmap's
[opencode entry page](../terminal-module-roadmap.md#opencode-entry-page). They
are the same kind of crop, taken on 2026-12-01 with the debug APKs from
`8262bc5` (CI run `46624548618`), `terminal_font=8`, the default 800 ms settle
replaced by `--settle 8000` (the TUI draws its entry page after its first row),
and `--command opencode`. Each original is 1440x3200; these copies keep the
status bar, the page title and the terminal, drop the white page below it, and
are resized to 720 px wide. No carrier name, SSID, account, key or repository
path is in frame; the prompt suggestion is opencode's random example.

| file | alt text | grid |
|---|---|---|
| `baselines/opencode-xterm-74x29.png` | The opencode entry page in the xterm fallback at 74 columns by 29 rows: tab row, block logo, prompt box and `2.4.3` version | xterm, fraction 0.337, `resize:{"cols":74,"rows":29,...}` |
| `baselines/opencode-xterm-74x44.png` | The opencode entry page in the xterm fallback at 74 columns by 44 rows | xterm, fraction 0.495, `resize:{"cols":74,"rows":44,...}` |
| `baselines/opencode-native-80x29.png` | The opencode entry page in the native terminal at 80 columns by 29 rows: tab row, block logo, prompt box, status row and `2.4.3` version | native, fraction 0.337, `resize:{"cols":80,"rows":29,...}` |
| `baselines/opencode-native-80x44.png` | The opencode entry page in the native terminal at 80 columns by 44 rows | native, fraction 0.506, `resize:{"cols":80,"rows":44,...}` |

## How the hero was made

The point of the repository is that the upstream agent runs on Bionic, and the
picture has to be that: a session inside Termux on the phone, not a desktop
terminal.

```console
$ opencode                          # Termux, native aarch64
$ capture start --dir run --ui      # screenstream 0.6.2
$ capture event opencode:answer
$ capture stop --dir run
$ capture frames --dir run --event opencode:answer --out frames
```

The session was new (`/new`), the prompt was a haiku request, and the answer is
the reply the model produced — one model call, no tools, about 1 m 23 s on the
phone. The tab bar is outside the crop on purpose: the other tabs are working
session names.

## Not pictured

The tail of `install.sh` with the installed version, and the companion app's
main and consent screens, are the issue's supporting pictures and are left for a
follow-up: the table above already carries the version `opencode --version`
prints, and the app screens belong beside its own section.
