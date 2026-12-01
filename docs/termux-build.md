# Building the Android app on Termux

This is the on-device counterpart to `.github/workflows/android.yml`: what a
fresh checkout needs on Termux, how the wrapper and the test-only dependencies
are pinned, and which toolchain this repository is on.

The app in `android/` builds on this phone with the JDK and the Android SDK that
are already installed. The two traps are that Gradle cannot see the SDK and that
the Maven `aapt2` is a glibc binary which cannot run on bionic.

## One command

```bash
# From the repository root:
tools/termux-build.sh                       # checkBuildEnv + assembleDebug
tools/termux-build.sh --offline assembleDebug assembleDebugAndroidTest
tools/termux-build.sh lintDebug             # any Gradle task, same environment
tools/termux-build.sh --check               # print the resolved SDK/aapt2, no build
```

The script:

1. reads `compileSdk` and `buildTools` from `android/gradle/libs.versions.toml`;
2. uses `sdk.dir` from `android/local.properties` when present, then
   `$ANDROID_HOME`, then `$ANDROID_SDK_ROOT`, then the Termux default
   `$HOME/android-sdk`;
3. validates that `platforms/android-<compileSdk>/android.jar` and
   `build-tools/<buildTools>` exist;
4. passes `-Pandroid.aapt2FromMavenOverride=$PREFIX/bin/aapt2` when Termux's
   bionic aapt2 is available and no override is configured in
   `~/.gradle/gradle.properties` or `AAPT2`;
5. passes `-Dandroid.home` (AGP's documented system property) and runs
   `android/gradlew` with `checkBuildEnv` plus the arguments you gave, defaulting
   to `assembleDebug`.

The explicit `-Dandroid.home` also survives a Gradle daemon that was started
earlier without `ANDROID_HOME`; Gradle does not refresh a reused daemon's
environment. The script never writes `local.properties`, so a clean checkout
stays clean.

## Building without the script

```bash
export ANDROID_HOME="$HOME/android-sdk"
cd android
./gradlew --offline assembleDebug
```

`-Dandroid.home="$HOME/android-sdk"` is an equivalent AGP system property and is
what `tools/termux-build.sh` passes, so a reused daemon cannot hide it.

If neither `ANDROID_HOME`/`ANDROID_SDK_ROOT`, `-Dandroid.home` nor `sdk.dir` is
set, Gradle stops while settings are evaluated with one message:

```
Android SDK not found: set ANDROID_HOME, or sdk.dir in android/local.properties.

On Termux, use the documented wrapper (it finds $HOME/android-sdk and
the bionic aapt2 for you):

    tools/termux-build.sh assembleDebug
...
```

For an IDE or a local file, copy `android/local.properties.example` to
`android/local.properties` and set `sdk.dir`. `local.properties` is gitignored
and must never be committed.

## What was verified here

The 8.7.3 / 8.9 line was verified on 2026-11-24 on Termux aarch64 / Android 15,
unrooted. The 9.5.2 / 9.9.2 line was verified on 2026-11-29 in a Linux sandbox
with JDK 17, platform 35 and build-tools 36.0.0; the `Termux smoke build` job
covers the phone for this line.

| item | value | where |
| --- | --- | --- |
| Gradle | 9.9.2 (wrapper; `distributionSha256Sum` checked against the downloaded archive) | sandbox |
| AGP | 9.5.2 (from `gradle/libs.versions.toml`) | sandbox |
| JDK | 17 (sandbox), OpenJDK 21.0.13 (phone, 8.7.3 line) | both |
| SDK | platform 35, build-tools 36.0.0 | sandbox |
| aapt2 | Termux 16.0.0.4, passed as `-Pandroid.aapt2FromMavenOverride=$PREFIX/bin/aapt2` | phone |
| clean checkout | `env -u ANDROID_HOME -u ANDROID_SDK_ROOT tools/termux-build.sh --offline assembleDebug assembleDebugAndroidTest` passed with no `local.properties` | phone |
| missing SDK | `tools/termux-build.sh --check` and Gradle settings each exit 1 with one actionable block | phone |
| missing aapt2 | the script exits 1 with `pkg install aapt2` | phone |
| `assembleDebug assembleDebugAndroidTest` | `BUILD SUCCESSFUL` | both |
| `lintDebug` | `BUILD SUCCESSFUL` (required in CI) | both |
| two clean `assembleRelease` runs | byte-identical APK | sandbox |
| `bash test/fdroid-metadata-test.sh` | all metadata checks passed | both |

## Requirements

- JDK 21. Termux's `openjdk-21` and CI's Temurin 21 are what this project is
  tested with; the app compiles to Java 17 bytecode. AGP 9.5 needs 17 as its
  floor.
- Android SDK with `platforms/android-35` and `build-tools/36.0.0`, the levels
  the catalog and CI use.
- Termux's bionic `aapt2`: `pkg install aapt2` (Google ships aapt2 for x86_64
  only).
- Network on the first run, or an already populated `~/.gradle` cache and
  `--offline`.

## Environment failures

`checkBuildEnv` prints one block instead of an AGP stack trace:

```
The Android build environment is not ready:
  - no Android SDK: export ANDROID_HOME=/path/to/android-sdk, or copy local.properties.example to local.properties and set sdk.dir
  - Android platform 35 is not installed in ...; run: sdkmanager "platforms;android-35"
  - Android build-tools 36.0.0 are not installed in ...; run: sdkmanager "build-tools;36.0.0"
  - no aapt2 override on Termux; add this to ~/.gradle/gradle.properties ...
  - the aapt2 override ... is not executable; run chmod +x ...
See docs/termux-build.md for a working Termux setup.
```

`tools/termux-build.sh` performs the same SDK/platform/build-tools checks before
it starts Gradle, and refuses to run on Termux when the bionic aapt2 is missing:

```
error: Termux's bionic aapt2 is missing. Install it with: pkg install aapt2
```

## Toolchain: AGP 9.5.2 / Gradle 9.9.2

The wrapper is Gradle 9.9.2 and the catalog pins AGP 9.5.2, the same pair the
sibling Android projects use. AGP 9.5 requires Gradle 9.6 or newer, JDK 17 or
newer and SDK Build Tools 36.0.0; `compileSdk` stays at 35.

Why this is safe to build on F-Droid, which builds the tagged commit:

- **Build Tools 36.0.0** has been in F-Droid's SDK transparency log since
  2025-03-13. 34 fdroiddata recipes already install it, and fdroiddata's
  `check apk` job installs it too, so an `assembleRelease` with AGP 9.5 is not
  reaching for an unvetted SDK component.
- **Gradle 9.9.2** is in the Gradle transparency log since 2026-11-20.
  fdroiddata does not pin a Gradle/AGP pair of its own: the recipe supplies
  `android/gradle/wrapper`, and the wrapper checksum below is what pins the
  distribution.
- The recipe installs both components explicitly before the build:

  ```yaml
      prebuild:
        - sdkmanager 'platforms;android-35' 'build-tools;36.0.0'
  ```

  so the build does not depend on whatever an image happens to ship.

`android.builtInKotlin=false` in `android/gradle.properties` keeps the upgrade
to the toolchain only. AGP 9 otherwise wires its built-in Kotlin support into
every variant: it adds about 636 KB of Kotlin runtime to an APK that contains no
Kotlin, and it changes the androidTest classpath. With the flag off the APK's
dex files contain no `kotlin` package, and the committed lockfile still
describes exactly the same module set (Gradle 9's `--write-locks` would only add
a one-line "how to regenerate" comment to its header).

The wrapper downloads Gradle 9.9.2 once; after that `--offline` builds work from
the Gradle user home. `assembleDebug`, `assembleDebugAndroidTest` and
`lintDebug` pass on this line, and two clean `assembleRelease` runs are
byte-identical (see `docs/reproducible-builds.md`).

## Wrapper integrity

`android/gradle/wrapper/gradle-wrapper.properties` pins:

```
distributionUrl=https\://services.gradle.org/distributions/gradle-9.9.2-bin.zip
distributionSha256Sum=971fcd7150ca4ba04852c0b2ca0d2d0ab9468e14b03473eab19528809914c76b
```

That is the checksum published at
<https://services.gradle.org/distributions/gradle-9.9.2-bin.zip.sha256>. The
wrapper itself refuses a distribution that does not match. The JAR is the one
`gradle wrapper --gradle-version 9.9.2 --distribution-type bin` writes under
9.9.2 (SHA-256
`621008afc4f5d59357fcf06ffa644dd5aade5e091bdc363742710445f73cdaf8`); the
`gradlew` launchers are unchanged because they only locate the JAR.

CI runs both halves:

- `gradle/actions/wrapper-validation@v6` checks the committed wrapper JAR
  against Gradle's published checksums;
- `bash tools/check-wrapper.sh --online` checks the URL/hash shape, the JAR
  contents, and compares `distributionSha256Sum` with Gradle's published
  `.sha256`.

The script works offline too (`tools/check-wrapper.sh`), which is what a phone
without network can use.

## Dependency boundary

Every version the Gradle build uses has one home, `android/gradle/libs.versions.toml`:
AGP, `compileSdk`/`minSdk`/`targetSdk`, `buildTools`, the Java bytecode level,
`versionCode`/`versionName`, the setup framework, the two Termux artifacts, the
native terminal module, JUnit, and the four `androidx.test` artifacts. The
plugin alias is the only plugin entry; no version literals remain in the build
files.

The app APK has exactly four runtime dependencies, all pinned exactly:

| coordinate | packaging | why |
| --- | --- | --- |
| `io.github.mbanucu:termux-setup-framework:0.2.1` | AAR | preflight, flow, shared screens and the Termux transport |
| `io.github.mbanucu:termux-run-command:0.1.0` | AAR | `TermuxCommand` builds the `RUN_COMMAND` intent |
| `io.github.mbanucu:termux-result:0.1.0` | JAR | `TermuxResult`/`TermuxResultDispatcher` parse the answer |
| `io.github.mbanucu:android-accessible-terminal:0.3.2` | AAR | the native `TerminalView`, the default surface |

They are published from `MBanucu/termux-setup-framework` tag `0.2.1`,
`MBanucu/termux-adb-bridge` tag `v0.1.0` and
`MBanucu/android-accessible-terminal` tag `0.3.2`, and resolved from Maven
Central, a host fdroiddata's source scanner knows. The framework declares the
other three as runtime dependencies, and this app declares them explicitly too,
so the whole set is visible in one catalog. The native terminal brings no
transitive dependencies, is GPL-3.0-or-later like the app, and requires
`minSdk 24`, which is this app's floor. The `termux-run-command` AAR exposes the
result JAR as an `api` dependency, but both are declared in the catalog and the
app so the pair is visible in one place. The shared setup screens use the
framework's transport. The app's own terminal page and the adb endpoint keep
`TermuxCommands`' `script`/`tee` wrapper and its own per-send `PendingIntent`
(a unique request code, and a request id in the extras) because the library's
`TermuxResultReceiver` only calls back for a parsed, non-null bundle and cannot
express the app's "Termux returned no result" fallback. It attaches that
`PendingIntent` to a library-built intent with
`TermuxIntentSpec.EXTRA_PENDING_INTENT`; that single line is the seam.
`RunCommandReceiver` formats the library's parsed result with the same text as
before and hands it to the page that is waiting for that request, so an answer
from a previous command cannot stop the page that has already started the next
one. `RunCommandResultTest` pins the text on a host JVM with
`./gradlew testDebugUnitTest` (no device).

The four `androidx.test` libraries are `androidTestImplementation` only and
JUnit is `testImplementation` only. The instrumented set is locked with Gradle
dependency locking:

- `android/app/gradle.lockfile` pins the `debugAndroidTestCompileClasspath` and
  `debugAndroidTestRuntimeClasspath` module versions, including transitives and
  the app artifacts the test compile classpath sees;
- `lockMode = STRICT`, so a version bump or a new transitive fails the build
  until the lockfile is regenerated with
  `./gradlew --write-locks assembleDebugAndroidTest`;
- the release APK resolves the four catalog pins directly and is not locked, so
  F-Droid's `assembleRelease` does not need the lockfile.

Dependency verification metadata is **not** committed. `--write-verification-metadata`
records the AGP plugin and its platform-specific build tools, and a file
generated on Termux records a different platform set from F-Droid's x86_64
buildserver; a global metadata file would then fail an otherwise-valid F-Droid
build with checksum errors. The lockfile pins versions portably; checksums of
the app and test artifacts can still be audited locally:

```bash
cd android
./gradlew --write-verification-metadata sha256 assembleDebugAndroidTest
```

Do not commit the generated file without checking it against the F-Droid
buildserver first.

## Configuration cache and deprecations

`org.gradle.configuration-cache=true` and `org.gradle.caching=true` are enabled
in `android/gradle.properties`. CI keeps `--no-daemon`.

Measured on this phone for the 8.7.3 / 8.9 line (Termux aarch64, Android 15,
JDK 21), with the wrapper and `--offline`:

| run | command | result |
| --- | --- | --- |
| cold, no config cache, no `build/` | `./gradlew --offline assembleDebug assembleDebugAndroidTest` | `BUILD SUCCESSFUL in 54s`, cache entry stored, 55s wall |
| warm, cache reused | same command | `BUILD SUCCESSFUL in 2s`, cache entry reused, 3s wall |
| lint | `./gradlew --offline lintDebug` | `BUILD SUCCESSFUL in 13s` |

`--warning-mode all` with a fresh configuration (no configuration-cache entry)
reports no project-owned Gradle 10 or Gradle 11 deprecations and no AGP
deprecation notices on the 9.5.2 / 9.9.2 line. The one notice this setup can
produce is AGP's `android.aapt2FromMavenOverride is experimental` option use,
which describes the documented Termux workaround rather than this project's
build logic; `android.sync.suppressAgpWarnings=UNSUPPORTED_PROJECT_OPTION_USE`
keeps it out of the build log.

## Lint is required

`lintDebug` is part of the CI build job, not advisory. Two errors that the
advisory job had been hiding were fixed:

- `android:windowLightNavigationBar` moved to `values-v27/themes.xml`, because it
  exists only from API 27 while `minSdk` is 24;
- the resize receiver's pre-API-33 `registerReceiver` call is annotated, because
  the exported-state flag does not exist before API 33.

Warnings remain warnings (`warningsAsErrors = false`); a new lint error fails the
build.

## Termux smoke gate

`tools/termux-build.sh` is the documented smoke build and the gate a contributor
runs before pushing. CI also has a `Termux smoke build` job in
`.github/workflows/android.yml`:

- it runs on `[self-hosted, termux]`;
- it is enabled by setting the repository variable
  `TERMUX_RUNNER_ENABLED=true` (set);
- without a runner the job stays queued, never green, so a missing host cannot
  claim a Termux build passed.

A runner is registered and online as of 2026-11-29. It is the XPLORE 2 phone
(aarch64, Android 15), the same device the project targets, labelled
`self-hosted`, `termux` and `android-arm64`; the last label is what
`e2e-arm64.yml` waits for.

### Why the runner runs under proot

Termux is bionic-only, so the official `actions/runner`
(`actions-runner-linux-arm64`, 2.338.2) needs two adjustments before its .NET
host starts:

- **ELF interpreter.** The runner binaries are glibc ELF. `patchelf
  --set-interpreter $PREFIX/glibc/lib/ld-linux-aarch64.so.1 --set-rpath
  '$ORIGIN:$ORIGIN/..:$PREFIX/glibc/lib'` is applied to
  `bin/Runner.Listener`, `bin/Runner.PluginHost`, `bin/Runner.Worker` and
  `externals/node20/bin/node`.
- **A readable root.** `Runner.Sdk/Util/IOUtil.ValidateExecutePermission`
  enumerates the runner directory and every ancestor for execute permission.
  `/data/data` is `drwxrwx--x system system`, which no app UID may enumerate, so
  a *native* Termux runner fails at startup with "Permission to read the
  directory contents is required". Only the iteration count is configurable
  (`AGENT_TEST_VALIDATE_EXECUTE_PERMISSIONS_FAILSAFE`), not the check. The
  runner therefore starts through `start-proot.sh`, which binds `/system`,
  `/apex`, `/vendor`, `/product`, `/proc`, `/dev`, `/sys`, `/storage` and the
  Termux tree into `$HOME/ghroot` and execs the listener there.

`start-proot.sh` also takes `termux-wake-lock`, because Android otherwise
freezes the process group between jobs.

### Surviving reboots

The runner is a `termux-services` unit, not a hand-started process:

- `$PREFIX/var/service/gha-runner/run` execs `start-proot.sh` and appends to
  `actions-runner/runner.log`;
- `.termux/boot/gha-runner` (Termux:Boot) waits 30 s for the network, starts
  `service-daemon`, runs `sv-enable gha-runner` and `sv up gha-runner`.

Check it with `gh api repos/MBanucu/opencode-termux-setup/actions/runners` or,
inside Termux, `sv status gha-runner`. A runner that is offline leaves the job
queued rather than failed, so check the runner before blaming the build.

The Ubuntu job cannot exercise the bionic aapt2 or the on-phone daemon, so it
does not replace this gate. Making `Termux smoke build` a required check is
still open (see the branch-protection issue); the job itself is no longer
opt-in.

## What this does not do

- It does not publish an APK or trigger F-Droid.
- It does not commit dependency verification metadata; see the dependency
  boundary above.
