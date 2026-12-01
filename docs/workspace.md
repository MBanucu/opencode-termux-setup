# Workspace map

The Termux setup work spans several repositories. This page is the index: which
repository owns which layer, which CI job is authoritative, and what a release
involves. Each repository's README and docs keep the detail; this is the map.
The two open epics that set the direction are
[#63](https://github.com/MBanucu/opencode-termux-setup/issues/63) (naming) and
[#65](https://github.com/MBanucu/opencode-termux-setup/issues/65) (shared
framework).

## Layers

```text
opencode-termux-setup              freebuff-native-termux
  opencode installer + setup app     Freebuff installer + APT + setup app
                \                    /
                 termux-setup-framework            (new; epic #65)
                   SetupAgent recipes + SetupFlow
                   Termux preflight + status pages
                      /            \
     android-accessible-terminal    termux-adb-bridge
       native TerminalView            termux-run-command / termux-result
                      \            /
                     Termux on the phone
            pkg · RUN_COMMAND · PTY · aarch64 Bionic
```

The arrows are dependencies, not a shared release train: every app pins the
library version it builds against. The phone tools sit beside the bottom layer:
`phone-tools` prepares the device and `termux-actions-runner` runs CI jobs on it.

## Repositories

| Repository | Owns | Default | F-Droid recipe | Release cadence |
| --- | --- | --- | --- | --- |
| [`opencode-termux-setup`](https://github.com/MBanucu/opencode-termux-setup) | opencode installer, APT/bootstrap docs, setup app | `main` | [recipe](../fdroiddata/io.github.mbanucu.opencodesetup.yml) (resubmit) | on demand: `v*` GitHub release + `android-v*` F-Droid tag; 0.4.1 latest |
| [`freebuff-native-termux`](https://github.com/MBanucu/freebuff-native-termux) | Freebuff installer, glibc shim, `.deb`, signed APT/Pages repo, setup app | `main` | [recipe](https://github.com/MBanucu/freebuff-native-termux/blob/main/fdroiddata/io.github.mbanucu.freebuffnative.yml) (resubmit) | on demand: `v*` package/APT, `android-v*` app; 1.2.0 package, 0.1.0 app |
| [`termux-setup-framework`](https://github.com/MBanucu/termux-setup-framework) | Shared `SetupAgent`/`SetupStatus` contract, `SetupFlow`, Termux preflight and status pages; no agent names | `main` | none (AAR) | not released; 0.1.0 planned in [#66](https://github.com/MBanucu/opencode-termux-setup/issues/66) |
| [`android-accessible-terminal`](https://github.com/MBanucu/android-accessible-terminal) | Native accessible `TerminalView` AAR used by both setup apps | `main` | none (AAR) | on demand: bare `X.Y.Z` tags to Maven Central; 0.3.2 latest ([RELEASING.md](https://github.com/MBanucu/android-accessible-terminal/blob/main/RELEASING.md)) |
| [`termux-adb-bridge`](https://github.com/MBanucu/termux-adb-bridge) | `termux-run-command` and `termux-result` libraries, plus the `phone-cmd` bridge | `main` | none (AAR/JAR + CLI) | on demand: `v*` tags to Maven Central; 0.1.0 current |
| [`phone-tools`](https://github.com/MBanucu/phone-tools) and [`termux-actions-runner`](https://github.com/MBanucu/termux-actions-runner) | Phone tooling: `phone-state`/`wake`/`unlock`/`prepare`/`reboot`, and the self-hosted runner install | `main` | none (PyPI/Nix) | `phone-tools` on demand, `v*` to PyPI; 0.1.x current. Runner follows `main` |

F-Droid: both app recipes are ready, but their merge requests are closed —
opencode [!58147](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/58147)
and freebuff [!58019](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/58019).
Resubmit after the next `android-v*` tag; the opencode RFP
([#4830](https://gitlab.com/fdroid/rfp/-/work_items/4830)) is still open.
[#71](https://github.com/MBanucu/opencode-termux-setup/issues/71) tracks
repointing `Builds.commit` after each squash merge.

Where to file: opencode app and framework-phase issues go to
`opencode-termux-setup` for now (epic #65 records the move); Freebuff app and
package issues go to `freebuff-native-termux`; AAT, bridge and phone-tools issues
go to their own repositories. `phone-link` is the USB/Wi-Fi tunnel, not part of
the setup flow. The device suites pull [`adb-harness`](https://github.com/MBanucu/adb-harness),
[`screenstream`](https://github.com/MBanucu/screenstream) and
[`test-timings`](https://github.com/MBanucu/test-timings) from
`test/requirements.txt`; these are test tools, not setup layers.

## CI map

**Use GitHub CI, not a local Gradle run.** GitHub Actions is the compiler of
record: it owns the SDK and toolchain, lint, the two-build reproducibility check
and the throwaway debug keystore. A local APK is not byte-identical to CI's, and
it cannot be paired with CI's androidTest APK because the signatures differ.
`tools/termux-build.sh` is the documented on-device smoke path, and CI runs the
same script on the phone runner. See [`docs/termux-build.md`](termux-build.md).
Both `F-Droid metadata` and `build debug apk` are required checks in the `main`
ruleset.

| Repository | Pull request | Main / tag | Release check |
| --- | --- | --- | --- |
| `opencode-termux-setup` | `F-Droid metadata`, `build debug apk` (both required) | `build debug apk`, `reproducible release build`, `ui-only`, `Termux smoke build` | `full e2e (arm64)` after publication ([#76](https://github.com/MBanucu/opencode-termux-setup/issues/76)) |
| `freebuff-native-termux` | `test` (installer, shim, package, APT, Android metadata) | `build debug apk`, `Termux smoke build`, `emulator-e2e`; `apt-repo` on `v*` | Exact-device aarch64 run on the phone; the emulator is compatibility coverage |
| `termux-setup-framework` | None yet | None yet | 0.1.0 via the AAT/termux-adb-bridge pattern ([#66](https://github.com/MBanucu/opencode-termux-setup/issues/66)); two-app matrix [#70](https://github.com/MBanucu/opencode-termux-setup/issues/70) |
| `android-accessible-terminal` | `ci` (JVM suite, AAR, probe) | `ci`, `emulator-e2e` | GitHub release publishes to Maven Central |
| `termux-adb-bridge` | `ci` | `ci`; `release` on `v*` | Tag publishes both libraries to Maven Central |
| `phone-tools` | `CI` | `CI`; `release` on `v*` | Tag publishes to PyPI |

### Release-time e2e

`e2e-arm64.yml` runs when an opencode GitHub release is published, so the release
and its APK are already public when the run starts. It checks out the release
tag, builds the app and test APKs on the phone, wakes and unlocks the device, and
runs the full `ui`, `pty` and real `install` groups. It is the only check that
proves the aarch64 Bionic install; the hosted `ui-only` job never installs
opencode. A red run gets a new tag, not a rebuilt asset: 0.4.0 was superseded by
0.4.1 for exactly this reason.
[#76](https://github.com/MBanucu/opencode-termux-setup/issues/76) tracks moving
the gate before publication. Freebuff's `emulator-e2e` is compatibility coverage;
its exact-device aarch64 run remains the release gate.

### The phone runner

Two self-hosted jobs use the same XPLORE 2 phone, with one runner registration
per repository:

- `Termux smoke build` (`self-hosted, termux`) runs `tools/termux-build.sh`.
- `full e2e (arm64)` (`self-hosted, android-arm64`) wakes and unlocks the phone,
  builds both APKs and runs the real `install` group.

An offline runner leaves the job queued, never green; there is no
`continue-on-error`, x86_64 fallback or conditional skip. Setup and recovery are
in [`docs/termux-build.md`](termux-build.md#why-the-runner-runs-under-proot) and
[`termux-actions-runner`](https://github.com/MBanucu/termux-actions-runner).

## Release checklist (opencode-termux-setup)

1. **Prepare.** Bump `versionCode`/`versionName` in
   `android/gradle/libs.versions.toml`, move the `CHANGELOG.md` entries under the
   new version, and add the matching fastlane changelog. Merge with green CI.
2. **Tag.** On the release commit on `main`, create both names:
   `android-vX.Y.Z` (the tree F-Droid builds) and `vX.Y.Z` (the GitHub release).
3. **Build.** The `android` workflow runs on the tag. Download the
   `opencode-termux-setup-debug-apk` artifact; do not build a release APK
   locally.
4. **Re-sign.** CI signs with a throwaway debug key. Strip `META-INF/*`, sign
   with the project keystore, run `apksigner verify`, check the signer SHA-256
   against the project fingerprint, and record the APK SHA-256. This is still
   manual; [#73](https://github.com/MBanucu/opencode-termux-setup/issues/73)
   adds `tools/release-sign.sh` and `docs/release.md`.
5. **Publish.** `gh release create vX.Y.Z` with the signed APK, its SHA-256 and
   the release notes. Publishing starts `full e2e (arm64)` only after the asset
   is public, so the run cannot prevent publication today
   ([#76](https://github.com/MBanucu/opencode-termux-setup/issues/76)). Treat a
   red run as a broken release: cut a new tag, never replace the published asset.
6. **F-Droid follow-up.** After the squash merge, point `Builds.commit` in
   [`fdroiddata/io.github.mbanucu.opencodesetup.yml`](../fdroiddata/io.github.mbanucu.opencodesetup.yml)
   at the commit reachable from `origin/main`, bump
   `CurrentVersion`/`CurrentVersionCode`, and resubmit the metadata (see the
   F-Droid note above). [`fdroiddata/README.md`](../fdroiddata/README.md) has
   the submission text, and
   [#71](https://github.com/MBanucu/opencode-termux-setup/issues/71) tracks
   automating the commit repoint.
7. **Verify.** Re-check `apksigner verify`, the downloaded asset's SHA-256, an
   in-place upgrade on the phone, and F-Droid's build once the merge request
   lands. The reproducibility check is in
   [`docs/reproducible-builds.md`](reproducible-builds.md).

Freebuff has two release lines: `v*` publishes the signed APT repository and
`android-v*` tags the setup app. Its F-Droid merge request (!58019) was closed;
resubmit it after the next app tag. See
[`docs/distribution.md`](https://github.com/MBanucu/freebuff-native-termux/blob/main/docs/distribution.md)
and its
[`fdroiddata/README.md`](https://github.com/MBanucu/freebuff-native-termux/blob/main/fdroiddata/README.md).

## Naming and framework epics

- [#63](https://github.com/MBanucu/opencode-termux-setup/issues/63) sets the
  user-visible naming: `<agent>-termux-setup` for launcher labels and F-Droid,
  with package IDs unchanged. Children: [#64](https://github.com/MBanucu/opencode-termux-setup/issues/64)
  (opencode) and [freebuff-native-termux#44](https://github.com/MBanucu/freebuff-native-termux/issues/44).
- [#65](https://github.com/MBanucu/opencode-termux-setup/issues/65) chooses the
  framework plus two thin apps. The framework repository is scaffolded; the
  contract and flow are [#66](https://github.com/MBanucu/opencode-termux-setup/issues/66)
  and [#67](https://github.com/MBanucu/opencode-termux-setup/issues/67), the
  migrations are [#68](https://github.com/MBanucu/opencode-termux-setup/issues/68)
  and [freebuff-native-termux#46](https://github.com/MBanucu/freebuff-native-termux/issues/46),
  supervision is [#69](https://github.com/MBanucu/opencode-termux-setup/issues/69),
  and the two-app CI matrix is [#70](https://github.com/MBanucu/opencode-termux-setup/issues/70).
