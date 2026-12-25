"""Summarize one configuration from adb logcat -v raw -s SoonerTiming:D."""
from collections import Counter, defaultdict
from math import ceil
from statistics import median
import sys


def report(lines):
    times = defaultdict(list)
    counts = Counter()
    start = stop = None
    for line in lines:
        stamp, _, event = line.strip().partition(" ")
        if not stamp.isdecimal():
            continue
        now = int(stamp)
        if event == "state Starting":
            start, stop = now, None
            counts["started"] += 1
        elif event == "first" and start is not None:
            times["start to first audio"].append(now - start)
            start = None
        elif event == "state Finishing":
            stop = now
        elif event in ("drained", "transcript", "formatted", "commit", "confirmed", "unconfirmed", "withheld"):
            counts[event] += 1
            if stop is not None:
                times["stop to " + event].append(now - stop)
        elif event in ("state Idle", "state Failed"):
            start = stop = None
    for event, count in counts.items():
        print(f"{event} {count}")
    for stage, values in times.items():
        values.sort()
        p95 = values[ceil(0.95 * len(values)) - 1]
        print(f"{stage} (n={len(values)}) median {median(values):g} ms, p95 {p95} ms")
    return 0 if times else 1


if __name__ == "__main__":
    sys.exit(report(sys.stdin))
