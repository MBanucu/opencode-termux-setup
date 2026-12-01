"""The Gradle-free sample build is the shared tool, vendored and pinned.

``samples/build.sh`` used to carry its own aapt2/javac/d8/package/sign pipeline.
That pipeline now lives in termux-apkbuild, so this checks the two things a copy
makes easy to get wrong: that the vendored files are exactly the pinned release,
and that no build step grew back into ``samples/build.sh``. The rest keeps the
sample script's own contract - dispatch, output path, the xterm assets and the
adb watcher - from changing with the migration.
"""

from __future__ import annotations

import hashlib
import re
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VENDOR = ROOT / "third_party" / "termux-apkbuild"


class VendoredToolTests(unittest.TestCase):
    def test_the_copy_reports_the_version_it_records(self):
        version = (VENDOR / "VERSION").read_text(encoding="utf-8").strip()
        self.assertTrue(version.startswith("termux-apkbuild "), version)
        reported = subprocess.run(
            [str(VENDOR / "bin" / "apkbuild"), "version"],
            capture_output=True, text=True, check=True).stdout.strip()
        # VERSION names the project and the tool names itself; the version number
        # is what both must agree on.
        self.assertEqual("apkbuild " + version.split()[-1], reported)

    def test_the_pin_has_the_assets_fix(self):
        # v1.2.0 passed `--assets` to aapt2 link, which only knows `-A`, so any
        # APK with an assets/ directory failed at link time. xterm-a11y has one.
        version = (VENDOR / "VERSION").read_text(encoding="utf-8").strip()
        parts = tuple(int(part) for part in version.split()[-1].split("."))
        self.assertGreaterEqual(parts, (1, 2, 1),
                                f"{version} predates the assets fix")

    def test_the_library_carries_the_same_version(self):
        version = (VENDOR / "VERSION").read_text(encoding="utf-8").strip()
        library = (VENDOR / "lib" / "apkbuild.sh").read_text(encoding="utf-8")
        match = re.search(r"(?m)^APKBUILD_VERSION=(\S+)$", library)
        self.assertIsNotNone(match, "APKBUILD_VERSION is gone from the library")
        self.assertEqual("termux-apkbuild " + match.group(1), version)

    def test_the_checksums_match_the_two_files(self):
        sums = (VENDOR / "SHA256SUMS").read_text(encoding="utf-8").splitlines()
        self.assertEqual(2, len(sums), sums)
        for line in sums:
            digest, name = line.split()
            path = VENDOR / name
            self.assertTrue(path.is_file(), f"{name} is missing")
            self.assertEqual(digest,
                             hashlib.sha256(path.read_bytes()).hexdigest(),
                             f"{name} does not match its checksum")

    def test_the_copy_is_the_tag_and_not_a_local_edit(self):
        # A consumer must be able to restore the release: the only files are the
        # two the vendor script copies and the two pin records it writes.
        present = sorted(path.relative_to(VENDOR).as_posix()
                         for path in VENDOR.rglob("*") if path.is_file())
        self.assertEqual(["SHA256SUMS", "VERSION", "bin/apkbuild",
                          "lib/apkbuild.sh"], present)


class BuildScriptTests(unittest.TestCase):
    def setUp(self):
        self.script = (ROOT / "samples" / "build.sh").read_text(encoding="utf-8")

    def test_it_resolves_the_vendored_tool_from_the_script(self):
        self.assertIn('apkbuild=$here/../third_party/termux-apkbuild/bin/apkbuild',
                      self.script)
        self.assertIn('"$apkbuild" version', self.script)

    def test_the_missing_copy_message_names_the_pin(self):
        self.assertIn("third_party/termux-apkbuild/VERSION", self.script)

    def test_it_builds_through_the_tool(self):
        self.assertIn('"$apkbuild" "${args[@]}"', self.script)
        self.assertIn("args=(apk --manifest", self.script)

    def test_no_build_step_of_its_own_came_back(self):
        for command in ("aapt2 link", "d8 --", "zipalign", "apksigner sign",
                        "javac -", "keytool"):
            self.assertNotIn(command, self.script,
                             f"build.sh runs {command!r} again instead of the tool")

    def test_the_dispatch_cases_are_unchanged(self):
        self.assertIn("    all)", self.script)
        self.assertIn("    test|--test)", self.script)
        self.assertIn('exec bash "$here/build.sh" xterm-a11y', self.script)
        self.assertIn('exec bash "$root/test/local-build.sh" --samples', self.script)

    def test_the_output_path_is_unchanged(self):
        self.assertIn('--out "$here/out/$app.apk"', self.script)

    def test_the_sample_conventions_reach_the_tool(self):
        self.assertIn('--manifest "$dir/AndroidManifest.xml"', self.script)
        self.assertIn('--sources "$dir/src"', self.script)
        self.assertIn('--res "$dir/res"', self.script)
        self.assertIn('--assets "$dir/assets"', self.script)
        self.assertIn("--jni-name", self.script)
        self.assertIn("--min-sdk 24", self.script)
        self.assertIn('--target-sdk "$api"', self.script)

    def test_the_xterm_assets_and_the_adb_watcher_stay_repository_code(self):
        # These are the sample's own, not build-tool work: one copy of xterm.js
        # in the repository, and a watcher that never fails the build.
        self.assertIn('"$root/android/app/src/main/assets/xterm"', self.script)
        self.assertIn('"$root/android/app/src/main/assets/terminal-mono.ttf"',
                      self.script)
        self.assertIn('ADB_CONNECT', self.script)
        self.assertIn("adb-harness is not installed", self.script)


class CITests(unittest.TestCase):
    def setUp(self):
        workflow = ROOT / ".github" / "workflows" / "android.yml"
        self.workflow = workflow.read_text(encoding="utf-8")

    def test_a_hosted_job_builds_the_sample(self):
        self.assertIn("ADB_CONNECT=0 bash samples/build.sh xterm-a11y",
                      self.workflow)

    def test_the_pin_is_checked_before_the_build(self):
        self.assertLess(self.workflow.index("sha256sum -c SHA256SUMS"),
                        self.workflow.index("bash samples/build.sh xterm-a11y"),
                        "the vendored checksums are checked after the build")

    def test_the_sample_job_installs_the_platform_it_builds_against(self):
        for package, count in (('"platforms;android-35"', 2),
                               ('"build-tools;36.0.0"', 2)):
            # The two Android jobs that build something install their own
            # packages; the sample build is one of them.
            self.assertGreaterEqual(self.workflow.count(package), count, package)


if __name__ == "__main__":
    unittest.main()
