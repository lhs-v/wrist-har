from __future__ import annotations

import csv
import hashlib
import json
import math
from collections import deque
from pathlib import Path

import numpy as np
import onnxruntime as ort


ROOT = Path(__file__).resolve().parents[1]
MODELS = ROOT / "models"
FIXTURES = ROOT / "validation"
CONFIG = json.loads((MODELS / "model_config.json").read_text(encoding="utf-8"))


def session(name):
    spec = CONFIG[name]
    path = MODELS / spec["file"]
    if hashlib.sha256(path.read_bytes()).hexdigest() != spec["sha256"]:
        raise ValueError(f"Invalid weights for {name}")
    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    options.inter_op_num_threads = 1
    net = ort.InferenceSession(str(path), options, providers=["CPUExecutionProvider"])
    for key, tensors in (("inputs", net.get_inputs()), ("outputs", net.get_outputs())):
        if {t.name: t.shape for t in tensors} != spec[key] or any(t.type != "tensor(float)" for t in tensors):
            raise ValueError(f"{name} {key} must match the float32 contract")
    return net


class Stream:
    def __init__(self):
        self.state = session("state")
        self.transition = session("transition")
        self.reset()

    def reset(self):
        self.raw = deque(maxlen=50)
        self.direction = np.zeros(3, np.float64)
        self.wave = np.zeros((1, 70, 15), np.float32)
        self.history = np.zeros((1, 47, 30), np.float32)
        self.samples = 0

    def update(self, sample):
        x = np.array(sample, dtype=np.float32) / np.float32(CONFIG["gravity_ms2"])
        self.raw.append(x)
        self.samples += 1
        mag = math.sqrt(float(np.sum(x * x, dtype=np.float64)))
        alpha = math.exp(-0.1 / 0.8)
        self.direction *= alpha
        self.direction += (1.0 - alpha) * x.astype(np.float64) / max(1e-8, mag)
        self.direction /= max(1e-10, np.linalg.norm(self.direction))
        vertical = float(self.direction @ x)
        horizontal = np.linalg.norm(x - vertical * self.direction)
        values = np.concatenate((
            x,
            4 * (x - np.mean(self.raw, axis=0, dtype=np.float64)),
            3 * (x - self.raw[-2]) if len(self.raw) > 1 else np.zeros(3),
            [5 * (mag - 1)],
            self.direction,
            [4 * (vertical - 1), 4 * horizontal],
        ))
        self.wave[:, :-1] = self.wave[:, 1:]
        self.wave[0, -1] = np.clip(values, -5.0, 5.0)
        if self.samples < 50 or (self.samples - 50) % 25:
            return None
        index = (self.samples - 50) // 25
        batch = {
            "wave": self.wave,
            "acc": np.asarray(self.raw)[None],
            "phase": np.array([(-index) % 4], np.float32),
            "fresh": np.array([index == 0], np.float32),
            "history": self.history,
            "history_mask": np.ones((1, 47, 1), np.float32),
            "filled": np.array([min(index, 47)], np.float32),
        }
        probabilities, token = self.state.run(["probs", "token"], batch)
        self.history[:, :-1] = self.history[:, 1:]
        self.history[:, -1] = token
        event_wave = self.wave[:, -50:]
        xyz = event_wave[0, :, :3]
        difference = (xyz[:10] - xyz[-10:]).mean(0, dtype=np.float64)
        delta = np.float32(np.linalg.norm(difference))
        gate = delta >= CONFIG["gate_g"]
        if gate:
            scores = self.transition.run(["probs"], {"wave": event_wave})[0][0]
        else:
            scores = np.zeros((50, 5), np.float32)
            scores[:, 0] = 1.0
        return delta, gate, probabilities[0], scores


def replay(stream=None):
    engine = stream if stream is not None else Stream()
    previous = None
    with (FIXTURES / "samples.csv").open(encoding="utf-8", newline="") as src:
        records = csv.reader(src)
        if next(records) != ["time_ns", "ax", "ay", "az"]:
            raise ValueError("Expected timestamp followed by X, Y, Z in m/s²")
        for row in records:
            ns = int(row[0])
            if previous is not None and ns - previous != 100_000_000:
                raise ValueError("Replay requires one continuous 10 Hz segment")
            previous = ns
            result = engine.update(row[1:])
            if result is not None:
                yield (ns, *result)


def check_mask():
    net = session("state")
    inputs = {x.name: np.zeros(x.shape, np.float32) for x in net.get_inputs()}
    inputs["filled"][:] = 47
    inputs["fresh"][:] = 1
    inputs["acc"][:, :, 2] = 1
    inputs["wave"][:, 20:, 2] = 1
    inputs["wave"][:, 20:, 12] = 1
    rng = np.random.default_rng(29)
    inputs["history"][:] = rng.normal(size=inputs["history"].shape)
    inputs["history_mask"][:, :-3] = 1
    first = net.run(None, inputs)
    inputs["history"][:, -3:] = 30
    masked = net.run(None, inputs)
    for a, b in zip(first, masked, strict=True):
        np.testing.assert_allclose(a, b, atol=1.e-7, rtol=0)
    inputs["history_mask"][:] = 1
    visible = net.run(None, inputs)
    if np.allclose(first[0], visible[0]):
        raise AssertionError("Mask has no effect on the state graph")
    inputs["history_mask"][:] = 0
    empty = net.run(None, inputs)
    inputs["filled"][:] = 0
    inputs["history_mask"][:] = 1
    cold = net.run(None, inputs)
    for a, b in zip(empty, cold, strict=True):
        np.testing.assert_allclose(a, b, atol=1.e-7, rtol=0)
    print("OK   sparse history excludes masked tokens from values and counts")


def check():
    check_mask()
    windows = calls = 0
    peaks = np.zeros(4, dtype=np.int32)
    errors = np.zeros(3)
    with (FIXTURES / "expected.csv").open(encoding="utf-8", newline="") as ref:
        targets = csv.reader(ref)
        next(targets)
        for (ns, delta, gate, state, events), row in zip(replay(), targets, strict=True):
            if ns != int(row[0]) or int(gate) != int(row[2]):
                raise ValueError(f"Unexpected schedule or gate at {ns}")
            expected = np.asarray(row[3:], dtype=np.float32)
            maximum = np.array([
                abs(float(delta) - float(row[1])),
                np.max(abs(state - expected[:13])),
                np.max(abs(events.ravel() - expected[13:])),
            ])
            if not np.isfinite(maximum).all() or np.any(maximum > [2e-6, 1e-4, 1e-4]):
                raise ValueError(f"Mismatch at {ns}, delta/state/event errors {maximum}")
            errors = np.maximum(errors, maximum)
            windows += 1
            calls += int(gate)
            peaks += events[:, 1:].max(0) >= CONFIG["threshold"]
    if windows < 49 or not 0 < calls < windows or not peaks.all():
        raise AssertionError("Fixture needs full history, both gate paths and all event directions")
    print(f"OK   {windows} windows   {calls} event calls   peaks per direction {peaks.tolist()}")
    print("Max absolute error   delta={:.3g} g   state={:.3g}   event={:.3g}".format(*errors))


if __name__ == "__main__":
    check()
