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
                 termux-setup-framework            (epic #65)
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
| [`opencode-termux-setup`](https://github.com/MBanucu/opencode-termux-setup) | opencode installer, APT/bootstrap docs, setup app | `main` | [recipe](../fdroiddata/io.github.mbanucu.opencodesetup.yml) (MR closed) | on demand: `v*` GitHub release + `android-v*` F-Droid tag; [0.6.1](https://github.com/MBanucu/opencode-termux-setup/releases/tag/v0.6.1) latest |
| [`freebuff-native-termux`](https://github.com/MBanucu/freebuff-native-termux) | Freebuff installer, glibc shim, `.deb`, signed APT/Pages repo, setup app | `main` | [recipe](https://github.com/MBanucu/freebuff-native-termux/blob/main/fdroiddata/io.github.mbanucu.freebuffnative.yml) (MR closed) | on demand: `v*` package/APT, `android-v*` app; 1.2.1 package, [0.3.0 app](https://github.com/MBanucu/freebuff-native-termux/releases/tag/android-v0.3.0) |
| [`termux-setup-framework`](https://github.com/MBanucu/termux-setup-framework) | Shared `SetupAgent`/`SetupStatus` contract, preflight, `SetupFlow`, screens and Termux transport; no agent names | `main` | none (AAR) | on demand: `X.Y.Z` tags to Maven Central; 0.3.2 latest, used by this app ([#68](https://github.com/MBanucu/opencode-termux-setup/issues/68)); two-app consumer matrix in framework CI |
| [`android-accessible-terminal`](https://github.com/MBanucu/android-accessible-terminal) | Native accessible `TerminalView` AAR used by both setup apps | `main` | none (AAR) | on demand: bare `X.Y.Z` tags to Maven Central; 0.3.3 latest ([RELEASING.md](https://github.com/MBanucu/android-accessible-terminal/blob/main/RELEASING.md)) |
| [`termux-adb-bridge`](https://github.com/MBanucu/termux-adb-bridge) | `termux-run-command` and `termux-result` libraries, plus the `phone-cmd` bridge | `main` | none (AAR/JAR + CLI) | on demand: `v*` tags to Maven Central; 0.1.0 current |
| [`phone-tools`](https://github.com/MBanucu/phone-tools) and [`termux-actions-runner`](https://github.com/MBanucu/termux-actions-runner) | Phone tooling: `phone-state`/`wake`/`unlock`/`prepare`/`reboot`, and the self-hosted runner install | `main` | none (PyPI/Nix) | `phone-tools` on demand, `v*` to PyPI; 0.1.x current. Runner follows `main` |

F-Droid: both metadata requests were closed by the maintainer under the
merge-request template and the three-month maintenance policy, and neither is
being resubmitted — opencode
[!60085](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/60085) and
freebuff
[!60082](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/60082).
The opencode RFP
([#4830](https://gitlab.com/fdroid/rfp/-/work_items/4830)) and the freebuff
RFP ([#4922](https://gitlab.com/fdroid/rfp/-/issues/4922)) are open.
The `fdroid commit guard` workflow checks that every `Builds.commit` stays
reachable from `main` after a squash merge; when it fails,
`tools/check-fdroid-commit.sh --fix --dry-run` prints a validated one-line fix.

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
| `opencode-termux-setup` | `F-Droid metadata`, `build debug apk` (both required) | `build debug apk`, `reproducible release build`, `ui-only`, `Termux smoke build` | `full e2e (arm64)` on the `v*` tag, before publication |
| `freebuff-native-termux` | `installer (…)`, `package (…)`, `build debug apk`, `F-Droid metadata` (all required) | `build debug apk`, `Termux smoke build`, `emulator-e2e`; `apt-repo` on `v*` | Exact-device aarch64 run on the phone; the emulator is compatibility coverage |
| `termux-setup-framework` | `Gradle wrapper`, `build and JVM tests` (both required) | `Gradle wrapper`, `build and JVM tests` | `release` publishes `X.Y.Z` to Maven Central; 0.3.2 latest ([RELEASING.md](https://github.com/MBanucu/termux-setup-framework/blob/main/RELEASING.md)), two-app matrix [#70](https://github.com/MBanucu/opencode-termux-setup/issues/70) |
| `android-accessible-terminal` | `ci` (JVM suite, AAR, probe) | `ci`, `emulator-e2e` | GitHub release publishes to Maven Central |
| `termux-adb-bridge` | `ci` | `ci`; `release` on `v*` | Tag publishes both libraries to Maven Central |
| `phone-tools` | `CI` | `CI`; `release` on `v*` | Tag publishes to PyPI |

### Release-time e2e

A push of a `v*` tag starts `e2e-arm64.yml` on the tagged tree, before a GitHub
release exists. It builds the app and test APKs on the phone, wakes and unlocks
the device, and runs the full `ui`, `pty` and real `install` groups. The release
must not be created until this run is green; the tag is the gate, and the release
only publishes the tree it tested. A manual dispatch is accepted only for a
`v*` tag, so a dispatch on `main` cannot green the gate for a tag. It is the only
check that proves the aarch64 Bionic install; the hosted `ui-only` job never
installs opencode. A red run gets a new tag, not a rebuilt asset: 0.4.0 was
superseded by 0.4.1 for exactly this reason. Freebuff's `emulator-e2e` is
compatibility coverage; its exact-device aarch64 run remains the release gate.

### The phone runner

Two self-hosted jobs use the same XPLORE 2 phone, with one runner registration
per repository:

- `Termux smoke build` (`self-hosted, termux`) runs `tools/termux-build.sh`.
- `full e2e (arm64)` (`self-hosted, android-arm64`) wakes and unlocks the phone,
  builds both APKs and runs the real `install` group. Its preflight requires
  exactly one authorised adb transport, fails on a second one, and exports the
  selected serial as `ANDROID_SERIAL`; disconnect a stale wireless transport
  before rerunning.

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
   Pushing `vX.Y.Z` starts the `android` build and `full e2e (arm64)`; the
   release does not exist yet.
3. **Build and e2e.** The `android` workflow builds on the tag and
   `full e2e (arm64)` tests it. Wait for both to be green; download the
   `opencode-termux-setup-debug-apk` artifact only then. Do not build a release
   APK locally.
4. **Re-sign.** CI signs with a throwaway debug key. Run `tools/release-sign.sh`
   with the project keystore; it first requires the latest `android` and
   `e2e-arm64` runs for the tag's commit to be green (the latest `android-v` run
   too when that tag has one), then strips `META-INF/*`, signs, verifies the
   signer SHA-256 against the project fingerprint and records the APK SHA-256.
   The keystore stays outside the checkout. `--skip-gate` is only an emergency
   bypass and must be recorded in the release notes. See
   [`docs/release.md`](release.md).
5. **Publish.** The script prints the `gh release create vX.Y.Z` command only
   after the latest runs are green. Create the release with the signed APK, its
   SHA-256 and the release notes; link the e2e run and name the tested tag and
   commit. The tag alone does not publish an APK: the release does. If the e2e
   is red, do not create the release; fix on `main` and cut a new tag. Never
   replace a published asset.
6. **F-Droid follow-up.** After the squash merge, point `Builds.commit` in
   [`fdroiddata/io.github.mbanucu.opencodesetup.yml`](../fdroiddata/io.github.mbanucu.opencodesetup.yml)
   at the commit reachable from `origin/main`; `CurrentVersion` and
   `CurrentVersionCode` were already set by the version-bump PR. Keep the
   metadata current without resubmitting it while the three-month maintenance
   policy applies. [`fdroiddata/README.md`](../fdroiddata/README.md) has the
   history. Run `tools/check-fdroid-commit.sh` after the merge; the `fdroid
   commit guard` workflow fails and prints a validated fix when `Builds.commit`
   is not reachable from `main`.
7. **Verify.** Re-check `apksigner verify`, the downloaded asset's SHA-256, an
   in-place upgrade on the phone, and F-Droid's build once the merge request
   lands. The reproducibility check is in
   [`docs/reproducible-builds.md`](reproducible-builds.md).

Freebuff has two release lines: `v*` publishes the signed APT repository and
`android-v*` tags the setup app. Its F-Droid merge request (!60082) is closed
under the same policy and is not being resubmitted. See
[`docs/distribution.md`](https://github.com/MBanucu/freebuff-native-termux/blob/main/docs/distribution.md)
and its
[`fdroiddata/README.md`](https://github.com/MBanucu/freebuff-native-termux/blob/main/fdroiddata/README.md).

## Naming and framework epics

- [#63](https://github.com/MBanucu/opencode-termux-setup/issues/63) sets the
  user-visible naming: `<agent>-termux-setup` for launcher labels and F-Droid,
  with package IDs unchanged. Children: [#64](https://github.com/MBanucu/opencode-termux-setup/issues/64)
  (opencode) and [freebuff-native-termux#44](https://github.com/MBanucu/freebuff-native-termux/issues/44).
- [#65](https://github.com/MBanucu/opencode-termux-setup/issues/65) chooses the
  framework plus two thin apps. The contract is merged
  ([#66](https://github.com/MBanucu/opencode-termux-setup/issues/66)); the flow
  is [#67](https://github.com/MBanucu/opencode-termux-setup/issues/67), the
  migrations are [#68](https://github.com/MBanucu/opencode-termux-setup/issues/68)
  and [freebuff-native-termux#46](https://github.com/MBanucu/freebuff-native-termux/issues/46),
  supervision is [#69](https://github.com/MBanucu/opencode-termux-setup/issues/69),
  and the two-app CI matrix is [#70](https://github.com/MBanucu/opencode-termux-setup/issues/70).
