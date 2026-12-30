import argparse
import json
from pathlib import Path

import numpy as np


BINS = (.88, .97, .995)
HOPS = 4
GRID_MS = 2500
FLOOR = .90


def read(path):
    with np.load(path, allow_pickle=False) as archive:
        arrays = [archive[k] for k in ("person", "segment", "pose", "confidence", "reference")]
    person, segment, pose, score, label = arrays
    if len(person) <= HOPS or not all(a.ndim == 1 and a.shape == person.shape for a in arrays):
        raise ValueError("Expected equally sized one-dimensional arrays with at least five rows")
    if any(a.dtype.kind not in "iu" for a in (person, segment, pose, label)):
        raise ValueError("Expected integer participant, segment and posture codes")
    if not np.isin(pose, [-1, 0, 1, 2]).all() or not np.isin(label, [-1, 0, 1, 2]).all():
        raise ValueError("Invalid posture code")
    if not np.isfinite(score).all() or np.any((score < 0) | (score > 1.00001)):
        raise ValueError("Invalid confidence")
    boundary = np.r_[True, (segment[1:] != segment[:-1]) | (person[1:] != person[:-1])]
    stream = boundary.cumsum()
    bucket = np.searchsorted(np.asarray(BINS, np.float32), score.astype(np.float32), side="right") - 1
    eligible = (bucket >= 0) & (pose >= 0) & (pose <= 1)
    return person, stream, pose, score, label, bucket, eligible


def mask(data, lag):
    _, stream, pose, _, label, bucket, eligible = data
    valid = (stream[:-lag] == stream[lag:]) & (label[lag:] >= 0)
    idx = np.flatnonzero(valid & eligible[:-lag])
    return idx, pose[idx], bucket[idx], label[idx + lag] == pose[idx], int(valid.sum())


def fit(data):
    values = np.zeros((2, len(BINS), HOPS))
    counts = np.zeros_like(values, dtype=int)
    for j in range(HOPS):
        _, pose, bucket, success, _ = mask(data, j + 1)
        for k in range(2):
            for b in range(len(BINS)):
                subset = success[(pose == k) & (bucket == b)]
                if len(subset) < 100:
                    raise ValueError("Fewer than 100 examples in a required cell")
                counts[k, b, j] = len(subset)
                values[k, b, j] = (subset.sum() + 1) / (len(subset) + 2)
    values = np.minimum.accumulate(values, axis=-1)
    values = np.minimum.accumulate(values[:, ::-1, :], axis=1)[:, ::-1, :]
    return values.round(5), counts


def evaluate(data, table):
    person, stream, y, score, label, _, _ = data
    rows = []
    for lag in range(1, HOPS + 1):
        idx, pose, bucket, success, total = mask(data, lag)
        if not len(idx):
            raise ValueError("No eligible evaluation windows for a required age")
        pred = table[pose, bucket, lag - 1]
        kept = pred >= FLOOR
        valid = (stream[:-lag] == stream[lag:]) & (label[lag:] >= 0)
        supported = valid & (y[:-lag] >= 0) & (y[:-lag] <= 1)
        change = (label[idx] >= 0) & (label[idx + lag] != label[idx])
        rows.append(dict(
            age_ms=lag * GRID_MS, eligible=len(idx), possible=total, people=len(np.unique(person[idx])),
            raw_brier=float(np.mean((score[idx] - success) ** 2)),
            learned_brier=float(np.mean((pred - success) ** 2)),
            all_known=int(supported.sum()),
            all_known_correct=int((label[lag:][supported] == y[:-lag][supported]).sum()),
            kept=int(kept.sum()), kept_correct=int(success[kept].sum()),
            kept_accuracy=float(np.mean(success[kept])) if kept.any() else None,
            change_eligible=int(change.sum()), change_kept=int((kept & change).sum()),
            change_kept_correct=int(success[kept & change].sum())))
    return rows


def main():
    parser = argparse.ArgumentParser(description="Fit a short-gap posture carry table and check held-out participants")
    parser.add_argument("fit", type=Path)
    parser.add_argument("evaluation", type=Path)
    parser.add_argument("--out", type=Path, default=Path("carry.json"))
    options = parser.parse_args()
    if options.out.resolve() in (options.fit.resolve(), options.evaluation.resolve()):
        parser.error("Output must differ from both input files")
    training = read(options.fit)
    test = read(options.evaluation)
    if np.intersect1d(training[0], test[0]).size:
        parser.error("Participant overlap")
    table, counts = fit(training)
    result = dict(fit_people=int(len(np.unique(training[0]))), test_people=int(len(np.unique(test[0]))),
                  step_ms=GRID_MS, floor=FLOOR, bins=BINS, probabilities=table.tolist(),
                  fit_support=counts.tolist(), held_out=evaluate(test, table))
    options.out.write_text(json.dumps(result, indent=2, allow_nan=False) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
