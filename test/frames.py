#!/usr/bin/env python3
"""Frames and still spans out of one screenstream run, when somebody asks.

``test/android-e2e.sh`` records the screen with screenstream into a run folder
and writes the helper's index beside the video::

    test/recordings/<run>/run.json            the index (marks, recording_from_ns)
    test/recordings/<run>/screen.mp4          the fragmented MP4
    test/recordings/<run>/screen.frames.csv   device_ns -> the frame's file time

Nothing is extracted while the tests run; this script is the "when asked" part.

    python3 test/frames.py list test/recordings/1712345678
    python3 test/frames.py extract test/recordings/1712345678 \\
        --names installed --out "$TMPDIR/frames"
    python3 test/frames.py extract test/recordings/1712345678 --all --out "$TMPDIR"
    python3 test/frames.py extract test/recordings/1712345678 --at 12.5,40 --out /tmp
    python3 test/frames.py idle test/recordings/1712345678 --only latency

``--at`` takes explicit seconds; ``--all`` takes a frame at every milestone and
``--names a,b`` picks a few. Frames are PNGs named after the milestone, or after
the second for an explicit ``--at``.

A milestone is already on the recording's clock: ``run.json`` stores the
``ui_marker`` reply's ``device_ns`` unchanged, and its offset is
``device_ns - recording_from_ns``. The frame sidecar then names the recorded
frame nearest that instant, and the extraction uses that frame's own ``pts_ms``
instead of fitting a host clock. ``list`` still prints the same
``<seconds>  <name>`` rows as before; the input is the helper's run folder.

``idle`` answers the other question a recording can be asked - where nothing on
screen moved - by subtracting the video from itself. Every still span is
reported as either work (inside a window a test declared with
``TestMilestones.busy``, such as the real uninstall and install) or latency
(the wait between an action and the page it opens). Only the second is time the
app could save.

The older sidecar form (``<run>.json`` with a ``milestones`` list and an
``<run>.mp4`` beside it, from a screenrecord run) is still readable, so a
recording kept from before this change does not lose its analysis.
"""

import argparse
import csv
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path


def ffmpeg():
    exe = shutil.which("ffmpeg")
    if not exe:
        sys.exit("ffmpeg not found; on Termux: pkg install ffmpeg")
    return exe


def load_index(path):
    with open(path, encoding="utf-8") as handle:
        return json.load(handle)


def read_timeline(path):
    """The frame sidecar as ``(recording_from_ns, [(device_ns, pts_ms, number)])``.

    Comment lines carry ``recording_from_ns``; the first non-comment line is the
    header and its three columns may be in any order. A malformed row is a
    hard error: a timeline that is silently short would put a milestone on the
    wrong picture.
    """
    base = None
    rows = []
    header = None
    with open(path, newline="", encoding="utf-8") as handle:
        for number, line in enumerate(handle, 1):
            stripped = line.strip()
            if not stripped:
                continue
            if stripped.startswith("#"):
                found = re.search(r"recording_from_ns=(\d+)", stripped)
                if found:
                    base = int(found.group(1))
                continue
            cells = next(csv.reader([stripped]))
            if header is None:
                header = [cell.strip() for cell in cells]
                missing = {"number", "pts_ms", "device_ns"} - set(header)
                if missing:
                    raise ValueError("line %d: the header has no %s column"
                                     % (number, ", ".join(sorted(missing))))
                continue
            try:
                values = {name: int(cells[index])
                          for index, name in enumerate(header)}
            except (ValueError, IndexError) as broken:
                raise ValueError("line %d: not a frame row: %s"
                                 % (number, line)) from broken
            rows.append((values["device_ns"], values["pts_ms"],
                         values["number"]))
    if header is None:
        raise ValueError("not a frame timeline: no header")
    return base, rows


def nearest(rows, device_ns):
    if not rows:
        return None
    return min(rows, key=lambda row: (abs(row[0] - device_ns), row[2]))


def resolve(run, milestones, recording):
    """Turn the CLI's run folder (or legacy index) into folder, index, video."""
    if run:
        path = Path(run)
        if path.is_dir():
            folder = path
            index_path = folder / "run.json"
        else:
            folder = path.parent
            index_path = path
    elif milestones:
        index_path = Path(milestones)
        folder = index_path.parent
    elif recording:
        # The old `--recording run.mp4 --at 12.5 --out DIR` form still works
        # without an index: explicit seconds do not need a milestone map.
        video = Path(recording)
        return video.parent, {}, video
    else:
        sys.exit("pass a run folder (or run.json), or --milestones")
    if not index_path.is_file():
        sys.exit("no run index: %s" % index_path)
    data = load_index(index_path)
    video = Path(recording) if recording else folder / "screen.mp4"
    if not recording and not video.is_file():
        # The pre-screenstream sidecar sat beside <run>.mp4.
        video = folder / (index_path.stem + ".mp4")
    return folder, data, video


def moments_of(data, folder):
    """The milestones as ``{name, seconds, device_ns, frame}`` rows."""
    base = data.get("recording_from_ns")
    moments = []
    if data.get("marks") is not None:
        for mark in data.get("marks") or []:
            offset = mark.get("offset_ns")
            if offset is None and base is not None and mark.get("device_ns") is not None:
                offset = int(mark["device_ns"]) - int(base)
            if offset is None:
                continue
            moments.append({
                "name": mark.get("name"),
                "device_ns": mark.get("device_ns"),
                "seconds": int(offset) / 1e9,
                "frame": None,
            })
    else:
        for mark in data.get("milestones") or []:
            moments.append({
                "name": mark.get("name"),
                "device_ns": None,
                "seconds": float(mark["seconds"]),
                "frame": None,
            })

    sidecar = folder / "screen.frames.csv"
    if sidecar.is_file() and any(m["device_ns"] is not None for m in moments):
        try:
            _, rows = read_timeline(sidecar)
        except (OSError, ValueError) as failed:
            print("  warning: %s; using the milestone offsets" % failed,
                  file=sys.stderr)
            rows = []
        for moment in moments:
            if moment["device_ns"] is None:
                continue
            point = nearest(rows, int(moment["device_ns"]))
            if point is not None:
                # The frame's own file time is the exact picture, even when the
                # milestone's device_ns falls between two captures.
                moment["seconds"] = point[1] / 1000.0
                moment["frame"] = point[2]
    return moments


def load_busy(data):
    return [span for span in (data.get("busy") or [])
            if isinstance(span.get("start"), (int, float))
            and isinstance(span.get("end"), (int, float))]


def pick(milestones, names, take_all):
    if take_all:
        return milestones
    wanted = [name.strip() for name in (names or "").split(",") if name.strip()]
    missing = [name for name in wanted
               if all(m["name"] != name for m in milestones)]
    if missing:
        sys.exit("no milestone named: " + ", ".join(missing))
    return [m for m in milestones if m["name"] in wanted]


def extract(recording, at, out_dir, name):
    os.makedirs(out_dir, exist_ok=True)
    exe = ffmpeg()
    target = os.path.join(out_dir, name)
    command = [
        exe, "-hide_banner", "-loglevel", "error", "-y",
        "-ss", "%.3f" % at["seconds"], "-i", recording,
        "-frames:v", "1", target,
    ]
    result = subprocess.run(command, capture_output=True, text=True)
    if result.returncode != 0:
        sys.exit("ffmpeg failed at %.2fs: %s" % (at["seconds"], result.stderr.strip()))
    size = os.path.getsize(target)
    frame = "" if at.get("frame") is None else "  frame %d" % at["frame"]
    print("  %-40s %7.2fs  %d bytes%s"
          % (os.path.basename(target), at["seconds"], size, frame))
    return target


def idle_spans(recording, threshold, minimum, fps):
    """The spans of the video in which the picture did not change.

    The video is subtracted from itself: every sampled frame has the one before
    it removed (``tblend``) and the mean difference in luma is read back
    (``signalstats``). A still screen scores a few hundredths, a terminal that is
    writing scores tens to hundreds, so the threshold sits in the gap between the
    two rather than in either crowd.
    """
    command = [
        ffmpeg(), "-hide_banner", "-nostats", "-loglevel", "error",
        "-i", recording,
        "-vf", "fps=%d,scale=240:-2,tblend=all_mode=difference,signalstats,"
               "metadata=print:key=lavfi.signalstats.YAVG:file=-" % fps,
        "-f", "null", "-",
    ]
    result = subprocess.run(command, capture_output=True, text=True)
    if result.returncode != 0:
        sys.exit("ffmpeg failed to read the recording: " + result.stderr.strip())

    series = []
    at = None
    for line in result.stdout.splitlines():
        header = re.match(r"frame:\d+\s+pts:\d+\s+pts_time:([0-9.]+)", line)
        if header:
            at = float(header.group(1))
            continue
        value = re.match(r"lavfi\.signalstats\.YAVG=([0-9.]+)", line)
        if value and at is not None:
            series.append((at, float(value.group(1))))

    step = 1.0 / fps
    spans = []
    start = None
    end = None
    for at, difference in series:
        if difference < threshold:
            start = at - step if start is None else start
            end = at
        elif start is not None:
            spans.append((start, end))
            start = None
    if start is not None:
        spans.append((start, end))
    return series, [(one, two) for one, two in spans if two - one >= minimum]


def work_of(span, busy):
    """The declared window a still span sits in, if it sits in one.

    A download or a removal is the app waiting on something it does not control:
    the screen is still, but the time is not the app's to save. Everything else
    that is still is a wait between an action and the page it opens.
    """
    middle = (span[0] + span[1]) / 2
    for window in busy:
        if window["start"] <= middle <= window["end"]:
            return window["name"]
    return None


def where(at, moments):
    """What was on screen at that second, said with the milestones around it."""
    before = [moment for moment in moments if moment["seconds"] <= at]
    after = [moment for moment in moments if moment["seconds"] > at]
    label = "after " + before[-1]["name"] if before else "before the first milestone"
    if after:
        label += ", before " + after[0]["name"]
    return label


def report_idle(recording, moments, busy, threshold, minimum, fps, only):
    series, spans = idle_spans(recording, threshold, minimum, fps)
    length = series[-1][0] if series else 0.0
    print("  recording: %s" % recording)
    print("  %d frames at %d fps, still for at least %.1fs, mean difference below %.2f"
          % (len(series), fps, minimum, threshold))
    rows = [(start, end, work_of((start, end), busy)) for start, end in spans]
    for start, end, work in rows:
        if only == "work" and not work:
            continue
        if only == "latency" and work:
            continue
        kind = ("work: " + work) if work else "latency"
        # The middle, not the start: a span that straddles a milestone belongs to
        # the side it mostly sits on.
        print("  %7.2f-%7.2fs  %5.2fs  %-22s %s"
              % (start, end, end - start, kind, where((start + end) / 2, moments)))
    if not length:
        return
    idle = sum(end - start for start, end, _ in rows)
    work = sum(end - start for start, end, named in rows if named)
    print("  %.1fs still of %.1fs (%.0f%%): %.1fs work in %d span(s), %.1fs latency in %d"
          % (idle, length, 100.0 * idle / length, work,
             sum(1 for _, _, named in rows if named), idle - work,
             sum(1 for _, _, named in rows if not named)))


def frame_name(moment):
    """A file name that says which moment it is, without collisions."""
    name = moment.get("name")
    if not name:
        return "at-%07.2f.png" % moment["seconds"]
    return name[:-4] if name.endswith(".png") else name + ".png"


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)

    listing = sub.add_parser("list", help="print the milestones a run recorded")
    listing.add_argument("run", nargs="?", help="run folder, or its run.json")
    listing.add_argument("--milestones", help="the run index (an older sidecar also works)")

    frame = sub.add_parser("extract", help="write PNG frames for chosen moments")
    frame.add_argument("run", nargs="?", help="run folder, or its run.json")
    frame.add_argument("--milestones", help="the run index (an older sidecar also works)")
    frame.add_argument("--recording", help="override the run's screen.mp4")
    frame.add_argument("--names", help="comma separated milestone names")
    frame.add_argument("--all", action="store_true", help="every milestone")
    frame.add_argument("--at", help="comma separated seconds")
    frame.add_argument("--out", required=True)

    still = sub.add_parser("idle", help="list the spans where the screen did not change")
    still.add_argument("run", nargs="?", help="run folder, or its run.json")
    still.add_argument("--milestones", help="the run index (an older sidecar also works)")
    still.add_argument("--recording", help="override the run's screen.mp4")
    still.add_argument("--threshold", type=float, default=1.0,
                       help="mean luma difference below which a frame counts as still")
    still.add_argument("--min", dest="minimum", type=float, default=1.5,
                       help="shortest span to report, in seconds")
    still.add_argument("--fps", type=int, default=2, help="frames compared per second")
    still.add_argument("--only", choices=("all", "work", "latency"), default="all",
                       help="show every span, only the work, or only the waits")

    args = parser.parse_args()
    # `list` deliberately has no `--recording`: a run folder names its own MP4,
    # and an old sidecar names `<run>.mp4`. Only the two frame commands accept
    # an override, so read it defensively rather than requiring it everywhere.
    recording = getattr(args, "recording", None)
    folder, data, video = resolve(args.run, args.milestones, recording)
    moments = moments_of(data, folder)

    if args.command == "list":
        if not moments:
            print("  no milestones recorded")
            return
        for moment in moments:
            frame = "" if moment.get("frame") is None else "  frame %d" % moment["frame"]
            print("  %7.2fs  %s%s" % (moment["seconds"], moment["name"], frame))
        return

    if not video.is_file():
        sys.exit("no such recording: %s" % video)

    if args.command == "idle":
        report_idle(str(video), moments, load_busy(data), args.threshold,
                    args.minimum, args.fps, args.only)
        return

    chosen = []
    if args.milestones or args.run:
        chosen.extend(pick(moments, args.names, args.all))
    if args.at:
        for text in args.at.split(","):
            text = text.strip()
            if text:
                chosen.append({"name": None, "seconds": float(text),
                               "device_ns": None, "frame": None})
    if not chosen:
        sys.exit("nothing to extract: pass --all, --names or --at")

    print("  recording: %s" % video)
    used = set()
    for moment in chosen:
        # A milestone marked by several cases shares its name; keep every frame
        # rather than letting each one overwrite the last.
        name = frame_name(moment)
        stem, suffix = os.path.splitext(name)
        count = 2
        while name in used:
            name = "%s-%d%s" % (stem, count, suffix)
            count += 1
        used.add(name)
        extract(str(video), moment, args.out, name)


if __name__ == "__main__":
    main()
