# Release checklist

The GitHub release asset is the CI-built debug APK re-signed with the project
key. The re-signing is the one step CI cannot do, because the keystore must stay
off GitHub. [`tools/release-sign.sh`](../tools/release-sign.sh) makes that step
one command and fails before upload when the APK, the signature or the key is
wrong.

Publication is gated by the tag: pushing `vX.Y.Z` starts both the `android`
build and the full aarch64 e2e run for that exact tree, and the release must not
be created until both are green. The tag can exist before the release; the APK
becomes public only when the release is created.

## Before you start

- `gh` is authenticated for `MBanucu/opencode-termux-setup` (`gh auth status`).
- A JDK 17 and Android build-tools are installed, so `apksigner` is on `PATH` or
  under `$ANDROID_HOME/build-tools`.
- `zip` is installed.
- The project keystore is available **outside this checkout**, with its alias and
  passwords.

The keystore is not in this repository and must not be. The maintainer's
[MEGA](https://mega.nz/) vault holds the encrypted backup in the
`opencode-termux-setup` folder; the share link and its password are in the
password manager, not in this repository. Do not paste the keystore, a password,
the MEGA share link or a password-file path into an issue, a pull request, a CI
log or shell history.

The expected signer SHA-256 is the `default_fingerprint` constant in
[`tools/release-sign.sh`](../tools/release-sign.sh). It is the same project key
that signed 0.3.0, 0.4.0 and 0.4.1. Print it with:

```bash
tools/release-sign.sh --help | sed -n 's/^Expected signer SHA-256 (default): //p'
```

Override it only when the key is rotated, with `--expected-fingerprint` or
`EXPECTED_FINGERPRINT`. Do not change it to make a mismatched APK pass.

## 1. Tag the release

Start from a green `main` with the version bump, changelog and F-Droid recipe
update merged. Tag the same commit twice: `vX.Y.Z` is the GitHub release tag and
`android-vX.Y.Z` is the tag F-Droid builds.

```bash
git switch main
git pull --ff-only
git tag vX.Y.Z
git tag android-vX.Y.Z
git push origin vX.Y.Z android-vX.Y.Z
```

Do not move a tag that has already been pushed: the Android artifact and the
e2e run are tied to it. If the release build or the e2e is wrong, fix it in a
new commit and use a new version.

## 2. Wait for the CI build and the full e2e

The tag push starts two workflows for the new tag: `android.yml`, which uploads
the release APK, and `e2e-arm64.yml`, which runs `full e2e (arm64)` on the
phone. Both must be green before anything is downloaded or published. The
release does not exist yet, so a queued or red e2e still blocks publication:

```bash
tag=vX.Y.Z
commit=$(git rev-parse "$tag^{commit}")
gh run list --repo MBanucu/opencode-termux-setup \
  --workflow android.yml --commit "$commit"
gh run list --repo MBanucu/opencode-termux-setup \
  --workflow e2e-arm64.yml --commit "$commit"
gh run watch <run-id> --repo MBanucu/opencode-termux-setup
```

The `build` job in the `android` run uploads the
`opencode-termux-setup-debug-apk` artifact; the `reproducible` job separately
proves the unsigned release build is byte-identical and does not upload the
release asset.

The `full e2e (arm64)` job builds both APKs from the same tag on the phone,
wakes and unlocks the device, and runs the full `ui`, `pty` and real `install`
groups. It is the only check that proves the aarch64 Bionic install. If the
runner is offline the job stays queued - never green - so wait for it; the
`android` run alone is not the gate. If the job is red, stop and cut a new tag
from a fix; never move the tag or publish that tree. A manual re-run must target
the tag (`gh workflow run e2e-arm64.yml --ref vX.Y.Z`); a dispatch on `main`
fails the guard instead of greening the tag.

## 3. Download the artifact

Only after both runs in step 2 are green:

```bash
gh run download <run-id> --repo MBanucu/opencode-termux-setup \
  --name opencode-termux-setup-debug-apk --dir "$HOME/releases/ci"
```

The artifact contains `app-debug.apk`. The APK is signed with CI's throwaway
debug key; the next step replaces that signature with the project key.

## 4. Sign and verify

Put the keystore path, alias and passwords in the environment so they do not end
up in shell history. `KEY_PASSWORD` may be omitted when the key and the keystore
use the same password; the script then uses the keystore password.

```bash
export KEYSTORE="$HOME/keystores/opencode-termux-setup-release.keystore"
export KEY_ALIAS='<alias>'
read -rsp 'Keystore password: ' KEYSTORE_PASSWORD; printf '\n'
read -rsp 'Key password: ' KEY_PASSWORD; printf '\n'
export KEYSTORE_PASSWORD KEY_PASSWORD

tools/release-sign.sh \
  --apk "$HOME/releases/ci/app-debug.apk" \
  --version X.Y.Z \
  --out "$HOME/releases/opencode-termux-setup-X.Y.Z.apk"
```

The script:

- refuses missing inputs and refuses a keystore or password file inside this
  checkout;
- copies the APK to a temporary directory, strips `META-INF/*`, signs it with
  `apksigner`, and verifies the signature;
- compares the signer SHA-256 with the project fingerprint and stops on a
  mismatch;
- prints the APK SHA-256, its size, the signer fingerprint and the exact
  `gh release create` / `gh release upload` command;
- refuses to overwrite an existing output or release asset unless `--force` is
  passed;
- removes its temporary files and never prints the passwords.

If the output says `signer SHA-256 mismatch`, stop. The APK or the key is wrong;
do not upload it and do not "fix" the expected fingerprint.

## 5. Create or upload the release

Create the release only after the `full e2e (arm64)` run for the tag is green.
The tag is already public; creating the release is what publishes the APK, so
this is where the pre-publication gate is enforced. Use the command the script
printed. If the release does not exist:

```bash
gh release create vX.Y.Z \
  "$HOME/releases/opencode-termux-setup-X.Y.Z.apk#opencode-termux-setup-X.Y.Z.apk" \
  --repo MBanucu/opencode-termux-setup \
  --title "X.Y.Z — <short title>" \
  --notes-file release-notes.md
```

New assets use `opencode-termux-setup-X.Y.Z.apk`; the 0.3.0–0.4.1 assets keep
their historical `opencode-setup-X.Y.Z.apk` names.

The script prints `--generate-notes`; replace it with `--notes-file` when you
have curated notes, as previous releases do. If the release already exists, use
the printed `gh release upload` command instead.

The script only adds `--clobber` when `--force` was passed. Do not replace an
existing asset by hand: re-run the script with `--force` only after confirming
that the replacement is intentional. The release notes should record the APK
SHA-256 and the signer fingerprint, name the tested commit (the `vX.Y.Z` tag),
and link the green `full e2e (arm64)` run. The 0.3.0 and 0.4.x notes record the
hash and fingerprint in the same form.

## 6. Verify the published asset

Download the asset again from the release and check the bytes that were actually
published:

```bash
verify_dir=$(mktemp -d)
gh release download vX.Y.Z \
  --repo MBanucu/opencode-termux-setup \
  --pattern opencode-termux-setup-X.Y.Z.apk \
  --dir "$verify_dir"
sha256sum "$verify_dir/opencode-termux-setup-X.Y.Z.apk"
apksigner verify --print-certs "$verify_dir/opencode-termux-setup-X.Y.Z.apk"
gh release view vX.Y.Z --repo MBanucu/opencode-termux-setup \
  --json assets --jq '.assets[] | "\(.name) \(.size) bytes"'
```

The SHA-256 must equal the value the script printed, the signer must be the
project fingerprint, and the asset name and size must match. Only then announce
the release.

## 7. F-Droid follow-up

The F-Droid recipe is [`fdroiddata/io.github.mbanucu.opencodesetup.yml`](../fdroiddata/io.github.mbanucu.opencodesetup.yml).
F-Droid builds its own APK with its own key, so its signer will not match the
project fingerprint.

1. Add a `Builds` entry for `X.Y.Z` with the new `versionName`, `versionCode` and
   the full commit hash of the `android-vX.Y.Z` tag. Do not rewrite an existing
   entry. Bump `CurrentVersion`/`CurrentVersionCode` if the recipe has them.
2. Keep `versionName`/`versionCode` in `android/gradle/libs.versions.toml`, the
   recipe, and `android/fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`
   in agreement.
3. Run the metadata check and open the fdroiddata merge request as described in
   [`fdroiddata/README.md`](../fdroiddata/README.md):

   ```bash
   bash test/fdroid-metadata-test.sh
   ```

4. After a squash merge, `Builds.commit` can name a commit that is no longer
   reachable from `main`. The `fdroid commit guard` workflow checks every
   `Builds.commit` and reports a validated one-line fix; run
   `tools/check-fdroid-commit.sh --ref origin/main` locally to check the same
   thing.

## If something goes wrong

- **Red e2e:** do not create the release. Fix the tree on `main`, push a new
  version tag and wait for its runs; never move the tag or publish the failed
  tree.
- **Queued e2e:** the phone runner is offline. The gate has not passed; wait for
  the runner and do not create the release.
- **Wrong signer:** stop. Check that `--keystore` and `--alias` point at the
  project key, not a debug or throwaway key. Never regenerate the project key:
  existing installs will refuse the update.
- **Existing asset:** the script refuses when it can see the asset. Re-run with
  `--force` only after confirming the replacement; the printed upload command
  then includes `--clobber`.
- **Lost keystore:** restore it from the MEGA backup. Do not create a new key for
  an existing app id.
- **CI artifact missing:** make sure you are looking at the run for the new tag,
  not at an earlier `main` or pull-request run. Pull requests compile the app but
  are not release runs.
