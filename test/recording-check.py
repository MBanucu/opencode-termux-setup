#!/usr/bin/env python3
"""Check that one run folder is the screenstream artifact the suite promises.

``test/android-e2e.sh`` calls this at the end of a recorded run, and CI calls it
on the run it uploads. It answers the acceptance questions without opening a
video player:

* ``run.json`` says ``source=screenstream`` and has a positive
  ``recording_from_ns``;
* the MP4 and its frame sidecar are there, and the sidecar's
  ``recording_from_ns`` is the run's;
* every milestone is on the device's elapsed-realtime clock - the control
  reply's ``device_ns``, or the test process's ``elapsedRealtimeNanos`` when the
  reply carried none - and has an offset that sits inside the recording;
  ``mark_clock`` names the clock and ``via`` names the source, so a fallback is
  explicit rather than a host time in disguise;
* the UI recorder left ``index.csv`` and ``events.ndjson``, so a failure has the
  tree as well as the pixels.

    python3 test/recording-check.py test/recordings/1712345678
    python3 test/recording-check.py test/recordings/1712345678 --require-marks

``--require-marks`` is for the suite's normal phases; ``--only`` runs may select
a class that marks nothing, so the script only warns there.
"""

import argparse
import json
import re
import sys
from pathlib import Path


def timeline_base(path):
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        found = re.search(r"recording_from_ns=(\d+)", line)
        if found:
            return int(found.group(1))
    return None


def timeline_rows(path):
    rows = 0
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        stripped = line.strip()
        if stripped and not stripped.startswith("#") and not stripped.startswith("number,"):
            rows += 1
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("run", help="the run folder, or its run.json")
    parser.add_argument("--require-marks", action="store_true",
                        help="fail when the run recorded no milestones")
    args = parser.parse_args()

    folder = Path(args.run)
    index = folder / "run.json" if folder.is_dir() else folder
    folder = index.parent
    failures = []

    def want(ok, message):
        print("  %s  %s" % ("ok   " if ok else "FAIL ", message))
        if not ok:
            failures.append(message)

    if not index.is_file():
        sys.exit("no run index: %s" % index)
    try:
        document = json.loads(index.read_text(encoding="utf-8"))
    except ValueError as failed:
        sys.exit("run.json is not JSON: %s" % failed)

    want(document.get("source") == "screenstream", "source=screenstream")
    want(isinstance(document.get("version"), str) and document["version"],
         "the screenstream version is named")
    base = document.get("recording_from_ns")
    want(isinstance(base, int) and base > 0,
         "recording_from_ns is a positive device time")

    video = folder / "screen.mp4"
    want(video.is_file() and video.stat().st_size > 0, "screen.mp4 exists and is not empty")

    sidecar = folder / "screen.frames.csv"
    want(sidecar.is_file(), "screen.frames.csv exists")
    if sidecar.is_file():
        want(timeline_base(sidecar) == base,
             "the frame sidecar's recording_from_ns is the run's")
        want(timeline_rows(sidecar) > 0, "the frame sidecar has frame rows")

    marks = document.get("marks") or []
    if args.require_marks:
        want(bool(marks), "at least one milestone was recorded")
    elif not marks:
        print("  warn   no milestones in this run (an --only selection may mark none)")
    want(document.get("mark_clock") == "elapsedRealtimeNanos",
         "mark_clock names the device elapsed-realtime clock")
    duration_ns = None
    if isinstance(document.get("duration_ms"), int):
        duration_ns = document["duration_ms"] * 1_000_000
    fallbacks = 0
    for mark in marks:
        name = mark.get("name") or "?"
        device_ns = mark.get("device_ns")
        offset = mark.get("offset_ns")
        via = mark.get("via") or "ui_marker"
        if via != "ui_marker":
            fallbacks += 1
        want(isinstance(device_ns, int),
             "milestone %r has a device-clock device_ns (%s)" % (name, via))
        want(mark.get("clock") == "elapsedRealtimeNanos",
             "milestone %r names the device clock" % name)
        want(isinstance(offset, int) and offset >= 0,
             "milestone %r has an offset into the recording" % name)
        if isinstance(offset, int) and duration_ns is not None:
            want(offset <= duration_ns,
                 "milestone %r sits inside the recording" % name)
        if isinstance(device_ns, int) and isinstance(base, int):
            want(device_ns >= base,
                 "milestone %r is after recording_from_ns" % name)

    if fallbacks:
        print("  warn   %d milestone(s) used the test-process clock fallback"
              % fallbacks)

    for name in ("index.csv", "events.ndjson"):
        want((folder / name).is_file(), "%s exists (the UI recorder ran)" % name)

    artifacts = document.get("artifacts") or {}
    want(artifacts.get("mp4") == "screen.mp4", "artifacts.mp4 names screen.mp4")
    want(artifacts.get("timeline") == "screen.frames.csv",
         "artifacts.timeline names screen.frames.csv")

    if failures:
        print("\n%d problem(s) in %s" % (len(failures), folder), file=sys.stderr)
        return 1
    print("\n%s is a complete screenstream run" % folder)
    return 0


if __name__ == "__main__":
    sys.exit(main())
