#!/usr/bin/env python3
"""What the garbage collector did in a server run, from its -Xlog:gc=info file.

    python gc_digest.py jvm-gc.log [--mark name=uptime_seconds ...]

Each mark starts a new part of the run (for example measured=95.0 stopping=400.5); without marks
the whole log is one part. For each part: pauses by cause, their total and longest time, the
highest heap use before and after a pause, and how often an allocation gave up because native code
held the heap (Java's "Retried waiting for GCLocker too often", which ends in an
OutOfMemoryError although the heap has room).
"""
import argparse
import json
import re
from collections import Counter

UPTIME = re.compile(r"^\[(\d+[.,]\d+)s\]")
PAUSE = re.compile(r"GC\(\d+\) Pause (\w+)(.*?) (\d+)M->(\d+)M\((\d+)M\) (\d+[.,]\d+)ms")
GAVE_UP = re.compile(r"Retried waiting for GCLocker too often")


def number(text):
    return float(text.replace(",", "."))


def digest(lines, marks=()):
    """marks: (name, uptime) pairs in order; the part before the first one is "start"."""
    marks = [("start", 0.0), *sorted(marks, key=lambda m: m[1])]
    parts = {name: {"pauses": Counter(), "pause_ms": 0.0, "longest_ms": 0.0,
                    "heap_before_max_mb": 0, "heap_after_max_mb": 0, "gave_up": 0}
             for name, _ in marks}
    for line in lines:
        at = UPTIME.match(line)
        if not at:
            continue
        uptime = number(at.group(1))
        part = parts[[name for name, since in marks if since <= uptime][-1]]
        if GAVE_UP.search(line):
            part["gave_up"] += 1
        m = PAUSE.search(line)
        if not m:
            continue
        kind, cause, before, after, _, ms = m.groups()
        part["pauses"][(kind + cause).strip()] += 1
        part["pause_ms"] = round(part["pause_ms"] + number(ms), 1)
        part["longest_ms"] = max(part["longest_ms"], number(ms))
        part["heap_before_max_mb"] = max(part["heap_before_max_mb"], int(before))
        part["heap_after_max_mb"] = max(part["heap_after_max_mb"], int(after))
    for part in parts.values():
        part["pauses"] = dict(part["pauses"].most_common())
    return parts


def main():
    p = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    p.add_argument("log")
    p.add_argument("--mark", action="append", default=[])
    args = p.parse_args()
    marks = [(m.split("=")[0], float(m.split("=")[1])) for m in args.mark]
    with open(args.log, encoding="utf-8", errors="replace") as f:
        print(json.dumps(digest(f, marks), indent=2))


if __name__ == "__main__":
    main()
