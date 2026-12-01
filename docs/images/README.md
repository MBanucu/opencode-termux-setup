# Images

The pictures the README shows, where they came from and how to make them again.
House rules: [MBanucu/phone-link-proxy#141](https://github.com/MBanucu/phone-link-proxy/issues/141).

| file | alt text | provenance |
|---|---|---|
| `termux-session.png` | An opencode session in Termux: the prompt "Write a haiku about a phone that codes", the agent's thought block, its answer — "Small screen starts to glow / Logic blooms beneath my thumbs / Phone writes its own code" — and the footer showing Big Pickle Default | screenstream 0.5.1, frame 0 of run `oc-run2`, 2026-11-30, Blackview XPLORE 2 (Android 15, DokeOS 4.2), opencode v2.4.2 from `$PREFIX/bin/opencode` (native aarch64, no proot). A new session, the prompt typed with `adb shell input text` (`%s` for spaces) and submitted with Enter; the thought block, the haiku and the stats line are the model's own reply. Two crops of that one frame (the exchange; the prompt box and the model footer) joined with an 8 px gap, cutting the tab bar with the neighbouring session names, the empty middle, the extra-keys row, the keyboard and the status bar. No account name, email, key or repository path is in the picture. 720x480, 95 KB. |

## How the hero was made

The point of the repository is that the upstream agent runs on Bionic, and the
picture has to be that: a session inside Termux on the phone, not a desktop
terminal.

```console
$ opencode                          # Termux, native aarch64
$ capture start --dir run --ui      # screenstream 0.5.1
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
