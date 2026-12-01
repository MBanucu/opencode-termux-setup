#!/usr/bin/env python3
"""Check that the setup app runs a pinned, checksum-verified installer.

Run from the repository root:

    python3 test/android-check.py

The app must run install.sh and uninstall.sh from the release tag that matches
``appVersionName``, never from ``main``. Any change to either script or to the
app version must update ``Commands.INSTALLER_TAG`` and both SHA-256 constants
in the same PR.

The tag itself is verified by the release checklist after it exists:
``git show android-vX.Y.Z:install.sh | sha256sum`` must equal the constant.
Before the tag exists, this check compares the constants with the working-tree
scripts, so the release PR cannot merge a stale pin.
"""

from __future__ import annotations

import hashlib
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
COMMANDS = ROOT / "android/app/src/main/java/io/github/mbanucu/opencodesetup/Commands.java"
VERSIONS = ROOT / "android/gradle/libs.versions.toml"
SCRIPTS = {"install": ROOT / "install.sh", "uninstall": ROOT / "uninstall.sh"}
HASH_FIELDS = {"install": "INSTALL_SHA256", "uninstall": "UNINSTALL_SHA256"}
COMMAND_FIELDS = {"install": "INSTALL", "uninstall": "UNINSTALL"}

failures = []


def check(message, condition):
    if condition:
        print(f"ok    {message}")
    else:
        failures.append(message)
        print(f"FAIL  {message}", file=sys.stderr)


def check_equal(message, actual, expected):
    if actual == expected:
        print(f"ok    {message}")
    else:
        failures.append(message)
        print(f"FAIL  {message}\n        expected: {expected}\n        actual:   {actual}",
              file=sys.stderr)


def java_string_constants(source):
    """Evaluate the class's String constants in declaration order.

    The expressions are string literals and earlier constants joined by ``+``;
    keeping this deliberately small makes the check independent of a Java
    parser while still reading the effective command instead of a comment.
    """
    field = re.compile(
        r"(?m)^[ \t]*(?:(?:private|public|protected)\s+)?"
        r"(?:static\s+final|final\s+static)\s+String\s+(\w+)\s*="
    )
    token = re.compile(r'"(?:\\.|[^"\\])*"|\b[A-Za-z_]\w*\b')
    escape = {"n": "\n", "t": "\t", "r": "\r", '"': '"', "'": "'", "\\": "\\"}
    values = {}
    for match in field.finditer(source):
        name = match.group(1)
        start = match.end()
        end = start
        in_string = False
        escaped = False
        while end < len(source):
            character = source[end]
            if in_string:
                if escaped:
                    escaped = False
                elif character == "\\":
                    escaped = True
                elif character == '"':
                    in_string = False
            elif character == '"':
                in_string = True
            elif character == ";":
                # The command strings contain semicolons, so the field ends
                # only at one outside a string literal.
                break
            end += 1
        if end >= len(source):
            raise SystemExit(f"unterminated Commands.{name} declaration")
        parts = []
        for part in token.findall(source[start:end]):
            if part.startswith('"'):
                parts.append(re.sub(r"\\(.)", lambda m: escape.get(m.group(1), m.group(1)),
                                    part[1:-1]))
            elif part in values:
                parts.append(values[part])
            else:
                raise SystemExit(f"cannot resolve {part!r} in Commands.{name}")
        values[name] = "".join(parts)
    return values


def main():
    source = COMMANDS.read_text()
    values = java_string_constants(source)

    required = ["INSTALLER_TAG", "INSTALL", "UNINSTALL", "UNINSTALL_PURGE", *HASH_FIELDS.values()]
    missing = [name for name in required if name not in values]
    if missing:
        print(f"FAIL  Commands.java is missing String constant(s): {', '.join(missing)}",
              file=sys.stderr)
        return 1

    version_match = re.search(r'(?m)^\s*appVersionName\s*=\s*"([^"]+)"\s*$',
                              VERSIONS.read_text())
    if not version_match:
        print(f"FAIL  no appVersionName in {VERSIONS.relative_to(ROOT)}", file=sys.stderr)
        return 1
    tag = values["INSTALLER_TAG"]
    expected_tag = "android-v" + version_match.group(1)
    check_equal(f"INSTALLER_TAG is android-v + appVersionName", tag, expected_tag)

    for script, field in HASH_FIELDS.items():
        digest = hashlib.sha256(SCRIPTS[script].read_bytes()).hexdigest()
        check_equal(f"Commands.{field} matches {SCRIPTS[script].name}", values[field], digest)

    for script, field in COMMAND_FIELDS.items():
        command = values[field]
        check(f"{field} downloads {script}.sh from {tag}",
              f"/{tag}/{script}.sh" in command)
        check(f"{field} does not fetch from /main/", "/main/" not in command)
        check(f"{field} verifies the checksum with sha256sum -c -",
              f"echo {values[HASH_FIELDS[script]]} ~/opencode-{script}.sh"
              f" | sha256sum -c -" in command)
        check(f"{field} runs only the checked script",
              f"bash ~/opencode-{script}.sh" in command)
        check(f"{field} does not pipe an unverified download to bash",
              "| bash" not in command)

    check_equal("UNINSTALL_PURGE appends --purge to the checked uninstaller",
                values["UNINSTALL_PURGE"], values["UNINSTALL"] + " --purge")

    if failures:
        print(f"\n{len(failures)} check(s) failed", file=sys.stderr)
        return 1
    print(f"\nall checks passed: the installer is pinned to {tag}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
