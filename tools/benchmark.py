import argparse
from time import perf_counter_ns

import numpy as np
import onnxruntime as ort

from verify import Stream, check, replay


class TimedSession:
    def __init__(self, runtime, elapsed):
        self.runtime = runtime
        self.elapsed = elapsed

    def run(self, outputs, inputs):
        start = perf_counter_ns()
        result = self.runtime.run(outputs, inputs)
        self.elapsed.append((perf_counter_ns() - start) / 1_000_000)
        return result


def measure(repeats):
    if not 1 <= repeats <= 100:
        raise ValueError("Choose 1 to 100 complete runs")
    check()
    state_times, event_times = [], []
    engine = Stream()
    engine.state = TimedSession(engine.state, state_times)
    engine.transition = TimedSession(engine.transition, event_times)
    for _ in replay(engine):
        pass
    state_times.clear()
    event_times.clear()
    for _ in range(repeats):
        engine.reset()
        for _ in replay(engine):
            pass
    print(f"ONNX Runtime {ort.__version__} CPU   one thread   {repeats} replays")
    for name, times in (("state", state_times), ("transition", event_times)):
        p50, p95 = np.percentile(times, (50, 95))
        print(f"{name}   n={len(times)}   p50={p50:.4f} ms   p95={p95:.4f} ms")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Measure warm CPU InferenceSession.run calls")
    parser.add_argument("--repeats", type=int, default=10)
    measure(parser.parse_args().repeats)
