#!/usr/bin/env python3
"""Record one suite run with screenstream and put the milestones on its clock.

``test/android-e2e.sh`` starts this in the background before the phases and
signals it with a stop file afterwards. It uses ``screenstream_client.run.Run``
for the whole lifecycle - install the pinned APK, grant the projection app-op,
start the capture, open the UI recorder, finalise and pull - so the run folder
is the one the screenstream contract describes:

    run.json              source, version, APK SHA, serial, recording_from_ns,
                          marks, gestures, artifacts, restore
    screen.mp4            the fragmented MP4 the app wrote
    screen.frames.csv     number,pts_ms,device_ns for every recorded frame
    index.csv             the UI recorder's index
    events.ndjson         the UI recorder's accessibility events
    ui-NNNNN.json         the UI recorder's snapshots
    latest.json           the newest snapshot
    actions.jsonl         the UI recorder's gesture log

``TestMilestones`` in the instrumentation makes one ``ui_marker`` control call
per milestone and logs the reply's ``device_ns``. Nothing on the host times it.
If the reply has no clock, the line falls back to the test process's
``SystemClock.elapsedRealtimeNanos()``, captured before the call, and names the
source with ``via:test-process``. Both sources are the same device
elapsed-realtime clock; ``run.json`` records the clock and each mark's source,
so a fallback is never mistaken for a host time. After ``Run.stop()`` that log
is merged into ``run.json``'s ``marks`` unchanged: the picture is at
``device_ns - recording_from_ns``, and ``screen.frames.csv`` names the exact
recorded frame. A ``busy`` window is merged the same way and is what
``test/frames.py idle`` uses to tell work from latency.

The APK is pinned by version and SHA-256. ``test/screenstream-apk.sh`` resolves
it (``SCREENSTREAM_APK`` or a cached download) and this script verifies it again
through ``Run`` before touching the device.

    python3 test/record.py run --out test/recordings/1 --apk screenstream.apk \\
        --marks-log logcat.txt --ready ready --stop stop
    python3 test/record.py merge test/recordings/1/run.json logcat.txt
    python3 test/record.py pin
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import time
from pathlib import Path

#: The screenstream release this suite records with. The APK file is pinned by
#: SHA-256, like every other downloaded artifact in this repository.
VERSION = "0.5.1"
SHA256 = "93839572e162f6081d6440333793b26576bb2f513bf45bc338583fd4c3efddba"

#: One logcat line from TestMilestones.mark() or TestMilestones.busy().
#: ``clock`` and ``via`` are optional so a log written before the fallback
#: existed still merges as a ui_marker mark.
MARK_LINE = re.compile(
    r"(milestone|busy-start|busy-end):(\S+) device_ns:(\d+)"
    r"(?: clock:(\S+))?(?: via:(\S+))?"
    r"(?: revision:(\d+))?(?: n:(\d+))?"
)


def _read_json(path: Path) -> dict:
    with path.open(encoding="utf-8") as handle:
        return json.load(handle)


def _write_json(path: Path, document: dict) -> None:
    temporary = path.with_suffix(path.suffix + ".tmp")
    temporary.write_text(
        json.dumps(document, indent=2, ensure_ascii=False) + "\n",
        encoding="utf-8",
    )
    os.replace(temporary, path)


def merge(run_json: str | os.PathLike[str], marks_log: str | os.PathLike[str]
          | None) -> tuple[int, int]:
    """Fold the instrumentation's device_ns marks into ``run.json``.

    A mark is already on the recording's clock: the number is the control
    reply's ``device_ns``, not a host time. The offset is the subtraction from
    ``recording_from_ns`` and nothing else. Re-merging the same log is
    idempotent, so a caller can run it again after a partial stop.
    """
    index = Path(run_json)
    document = _read_json(index)
    base = document.get("recording_from_ns")
    if not isinstance(base, int) or base <= 0:
        base = None

    marks = list(document.get("marks") or [])
    known = {(mark.get("name"), mark.get("device_ns")) for mark in marks}
    busy = list(document.get("busy") or [])
    # Re-merging the same log (a retry after a partial stop) must not append a
    # second copy of a declared span.
    known_busy = {(span.get("name"), span.get("device_ns_start"),
                   span.get("device_ns_end")) for span in busy}
    opened: dict[str, int] = {}
    # Which device clock produced each mark. Both the control reply and the
    # test-process fallback are elapsed-realtime nanoseconds; recording the
    # source makes a fallback visible in run.json instead of silently mixing
    # clocks.
    clocks: dict[str, int] = {}

    log = Path(marks_log) if marks_log else None
    lines = []
    if log is not None and log.is_file():
        lines = log.read_text(encoding="utf-8", errors="replace").splitlines()

    for line in lines:
        found = MARK_LINE.search(line)
        if found is None:
            continue
        kind, name = found.group(1), found.group(2)
        device_ns = int(found.group(3))
        clock = found.group(4) or "elapsedRealtimeNanos"
        via = found.group(5) or "ui_marker"
        clocks[clock] = clocks.get(clock, 0) + 1
        if kind == "milestone":
            if (name, device_ns) in known:
                continue
            known.add((name, device_ns))
            offset = None if base is None else device_ns - base
            marks.append({
                "name": name,
                "device_ns": device_ns,
                "offset_ns": offset,
                "offset_ms": None if offset is None else offset / 1e6,
                "revision": int(found.group(6)) if found.group(6) else None,
                "n": int(found.group(7)) if found.group(7) else None,
                "source": "ui_marker",
                "clock": clock,
                "via": via,
                "at": None,
                "note": ("instrumentation ui_marker" if via == "ui_marker"
                         else "instrumentation fallback (test process clock)"),
                "frame": None,
            })
        elif kind == "busy-start":
            opened[name] = device_ns
        elif name in opened:
            start = opened.pop(name)
            if (name, start, device_ns) in known_busy:
                continue
            known_busy.add((name, start, device_ns))
            busy.append({
                "name": name,
                "device_ns_start": start,
                "device_ns_end": device_ns,
                "start": None if base is None else (start - base) / 1e9,
                "end": None if base is None else (device_ns - base) / 1e9,
                "clock": clock,
                "via": via,
            })

    marks.sort(key=lambda mark: (mark.get("offset_ns") is None,
                                 mark.get("offset_ns") or 0))
    busy.sort(key=lambda span: span.get("start") or 0)
    document["marks"] = marks
    document["busy"] = busy
    document["milestone_source"] = "instrumentation"
    # State the clock plainly: the recording and every mark share the device's
    # elapsed-realtime nanoseconds. ``fallback_marks`` counts the marks whose
    # provider reply carried no device_ns.
    document["mark_clock"] = "elapsedRealtimeNanos"
    document["fallback_marks"] = sum(
        1 for mark in marks if mark.get("via") == "test-process")
    document["mark_clocks"] = clocks
    _write_json(index, document)
    return len(marks), len(busy)


def record(args: argparse.Namespace) -> int:
    # Imported here so `pin` and `merge` work on a machine without the client
    # installed; only a real recording needs it.
    try:
        from screenstream_client.run import Run
    except ImportError as failed:  # pragma: no cover - the harness reports it
        print("screenstream-client is not installed: %s" % failed, file=sys.stderr)
        return 3

    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    ready = Path(args.ready)
    stop = Path(args.stop)

    run = Run(
        out=out,
        serial=args.serial or None,
        apk=args.apk,
        version=VERSION,
        sha256=SHA256,
        record=True,
        ui_record=True,
    )
    try:
        run.start()
    except BaseException as failed:  # noqa: BLE001 - reported, then a named exit
        ready.write_text("failed\n%s\n" % failed, encoding="utf-8")
        print("recording did not start: %s" % failed, file=sys.stderr)
        return 3

    ready.write_text("ok\n", encoding="utf-8")
    print("recording to %s" % out, flush=True)

    deadline = time.monotonic() + args.max_seconds
    try:
        while not stop.exists():
            if time.monotonic() >= deadline:
                print("recording reached its %.0fs bound" % args.max_seconds,
                      file=sys.stderr)
                break
            time.sleep(0.25)
    except KeyboardInterrupt:
        pass

    status = 0
    try:
        run.stop()
    except BaseException as failed:  # noqa: BLE001 - still pull and merge
        print("recording did not stop cleanly: %s" % failed, file=sys.stderr)
        status = 1

    index = out / "run.json"
    if index.is_file():
        marks, spans = merge(index, args.marks_log)
        print("  %d milestone(s), %d declared busy span(s) -> %s"
              % (marks, spans, index), flush=True)
    else:
        print("no run.json was written in %s" % out, file=sys.stderr)
        status = status or 1
    return status


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=__doc__,
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    commands = parser.add_subparsers(dest="command", required=True)

    commands.add_parser("pin", help="print the pinned screenstream version and SHA")

    runner = commands.add_parser("run", help="record until the stop file appears")
    runner.add_argument("--out", required=True, help="the run folder")
    runner.add_argument("--apk", required=True, help="the pinned screenstream APK")
    runner.add_argument("--serial", default="", help="adb serial; empty means adb's default")
    runner.add_argument("--marks-log", required=True,
                        help="logcat file the instrumentation's marks land in")
    runner.add_argument("--ready", required=True,
                        help="written 'ok' once the recording is live, 'failed' otherwise")
    runner.add_argument("--stop", required=True, help="stop file the harness touches")
    runner.add_argument("--max-seconds", type=float, default=21600.0,
                        help="bound on one recording (default 6 hours)")

    merged = commands.add_parser("merge", help="fold a marks log into run.json again")
    merged.add_argument("run_json")
    merged.add_argument("marks_log")

    args = parser.parse_args(argv)
    if args.command == "pin":
        print("%s %s" % (VERSION, SHA256))
        return 0
    if args.command == "merge":
        marks, spans = merge(args.run_json, args.marks_log)
        print("  %d milestone(s), %d declared busy span(s)" % (marks, spans))
        return 0
    return record(args)


if __name__ == "__main__":
    sys.exit(main())
