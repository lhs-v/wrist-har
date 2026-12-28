import argparse
import csv
from pathlib import Path
from compare import load, summary

fixtures = Path(__file__).resolve().parents[1] / "validation"

def rows(path):
    with path.open(encoding="utf-8-sig", newline="") as src:
        return list(csv.DictReader(src))

def verify(states, events):
    reference = rows(fixtures / "expected.csv")
    filtered = rows(fixtures / "filtered.csv")
    actual = load(states)
    if len(reference) != len(actual):
        raise ValueError("Select a single complete three-minute replay")
    expected_events = []
    worst = 0.0
    for row, ref, decision in zip(actual, reference, filtered, strict=True):
        if row["source_ns"] != ref["last_sample_ns"] or row["source_ns"] != decision["last_sample_ns"]:
            raise ValueError("Time mismatch")
        if (row["pose"], row["movement"]) != (decision["pose"], decision["movement"]):
            raise ValueError(f"State mismatch at {row['source_ns']}")
        if (row["triggered"] == "true") != (ref["gate"] == "1"):
            raise ValueError("Gate mismatch")
        for k in range(13):
            diff = abs(float(row[f"raw{k}"]) - float(ref[f"p{k}"]))
            if not diff <= .0001:
                raise ValueError("Probability mismatch")
            worst = max(worst, diff)
        for direction in (1, 2, 3, 4):
            values = [float(ref[f"e{5*t + direction}"]) for t in range(50)]
            if max(values) >= .99:
                peak = int(row["time_ms"]) - 100 * (49 - values.index(max(values)))
                expected_events.append((peak, direction, max(values)))
    observed = rows(events)
    for event, (peak, direction, score) in zip(observed, expected_events, strict=True):
        if int(event["peak_ms"]) != peak or int(event["direction"]) != direction:
            raise ValueError("Peak time or direction mismatch")
        if not abs(float(event["score"]) - score) <= .0001:
            raise ValueError("Event probability mismatch")
    print("PASS", summary(actual), "max state error", worst, "events", len(observed))

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Check one complete replay on a device")
    parser.add_argument("states", type=Path)
    parser.add_argument("events", type=Path)
    args = parser.parse_args()
    verify(args.states, args.events)
