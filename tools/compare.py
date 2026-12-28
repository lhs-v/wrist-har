import argparse
import csv
import math
import statistics
from pathlib import Path

def load(path):
    with path.open(encoding="utf-8-sig", newline="") as file:
        rows = list(csv.DictReader(file))
    if not rows:
        raise ValueError(f"Empty log {path.name}")
    if len(rows) > 100000:
        raise ValueError("Select a single session")
    times = [int(r["source_ns"]) for r in rows]
    if any(b <= a for a, b in zip(times, times[1:])):
        raise ValueError("Select one session with increasing source timestamps")
    return rows

def summary(rows):
    times = sorted(float(r["latency_ms"]) for r in rows)
    count = len(rows)
    return dict(windows=count, gates=sum(r["triggered"] == "true" for r in rows),
                median_ms=round(statistics.median(times), 3),
                p95_ms=round(times[math.ceil(count * .95)-1], 3),
                max_gap_counter=max(int(r["gaps"]) for r in rows))

def pairs(left, right, tolerance):
    j = 0
    for a in left:
        ns = int(a["source_ns"])
        while j < len(right) and int(right[j]["source_ns"]) < ns - tolerance:
            j += 1
        if j == len(right):
            break
        if abs(int(right[j]["source_ns"]) - ns) <= tolerance:
            yield a, right[j]
            j += 1

def compare(first, second, tolerance_ms):
    if not 0 <= tolerance_ms < 1250:
        raise ValueError("Tolerance must be 0..1249 ms")
    matches = list(pairs(first, second, tolerance_ms * 1000000))
    if not matches:
        raise ValueError("No common windows in the same sensor time domain")
    def equal(a, b):
        return a["pose"] == b["pose"] and a["movement"] == b["movement"]
    known = [(a, b) for a, b in matches if all(v[k] != "-1" for v in (a, b) for k in ("pose", "movement"))]
    return dict(paired=len(matches), left_only=len(first)-len(matches), right_only=len(second)-len(matches),
                matching_including_unknown=sum(equal(a, b) for a, b in matches),
                both_known=len(known), known_matching=sum(equal(a, b) for a, b in known),
                gate_matching=sum(a["triggered"] == b["triggered"] for a, b in matches),
                max_offset_ms=max(abs(int(a["source_ns"]) - int(b["source_ns"])) for a,b in matches)/1e6)

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Compare two prediction logs sharing the same sensor clock.")
    parser.add_argument("first", type=Path)
    parser.add_argument("second", type=Path, nargs="?")
    parser.add_argument("--tolerance-ms", type=int, default=0)
    args = parser.parse_args()
    left = load(args.first)
    print(args.first.name, summary(left))
    if args.second:
        right = load(args.second)
        print(args.second.name, summary(right))
        print(compare(left, right, args.tolerance_ms))
