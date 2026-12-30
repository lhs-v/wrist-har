package dev.wristhar.sdk;

import ai.onnxruntime.OrtException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class WristRecognizer implements AutoCloseable {
    public static final long STEP_NS = 100_000_000L;
    public static final long MAX_GAP_NS = 250_000_000L;
    public static final long HISTORY_GAP_NS = 10_000_000_000L;
    public static final long CARRY_LIMIT_MS = 10_000L;
    public static final float MIN_CARRY = .90f;
    private static final float[][][] CARRY = {
            {{.73313f,.73003f,.72662f,.72343f},{.92797f,.92675f,.92598f,.92492f},{.98909f,.98868f,.98789f,.98745f}},
            {{.82666f,.82496f,.82332f,.82151f},{.92330f,.92323f,.92293f,.92238f},{.98982f,.98981f,.98981f,.98981f}}
    };

    public static float carryReliability(int pose, float score, long elapsedMs) {
        if (pose < 0 || pose >= CARRY.length || !Float.isFinite(score) || score < .88f || score > 1.00001f
                || elapsedMs < 0 || elapsedMs > CARRY_LIMIT_MS) return 0;
        int band = score >= .995f ? 2 : score >= .97f ? 1 : 0;
        return CARRY[pose][band][(int)(Math.max(0, elapsedMs - 1) / 2500)];
    }
    public static final float GATE_G = 0.24650973081588745f;
    public static final int UNKNOWN = -1, UPRIGHT = 0, SEATED = 1, LYING = 2;
    public static final int STILL = 0, WALK = 1, OTHER = 2;
    public static final int SIT_DOWN = 1, STAND_UP = 2, LIE_DOWN = 3, RISE = 4;

    public static final class Event {
        public final int code;
        public final long timeNs;
        public final float confidence;
        Event(int code, long timeNs, float confidence) {
            this.code = code;
            this.timeNs = timeNs;
            this.confidence = confidence;
        }
    }

    public static final class Result {
        public final long timeNs;
        public final int pose, movement;
        public final int historyWindows, missingWindows;
        public final long gapNs;
        public final boolean interrupted;
        public final float deltaG;
        public final boolean triggered;
        public final float[] probabilities, scores, temporal;
        public final List<Event> events;
        Result(long time, TemporalFilter filter, float delta, float[] p, float[] timeline, List<Event> events,
               TimedHistory history, long gap, boolean interruption) {
            timeNs = time;
            historyWindows = history.valid + 1;
            missingWindows = history.span - history.valid;
            gapNs = gap;
            interrupted = interruption;
            pose = filter.pose();
            movement = filter.movement();
            deltaG = delta;
            triggered = delta >= GATE_G;
            probabilities = p;
            scores = filter.scores.clone();
            temporal = timeline;
            this.events = Collections.unmodifiableList(events);
        }
    }

    private final Graph state, event;
    private final FeatureBuffer data = new FeatureBuffer();
    private final TemporalFilter filter = new TemporalFilter();
    private final TimedHistory history = new TimedHistory();
    private final long[][] ends = new long[5][2], peaks = new long[5][2];
    private long pendingGap;
    private boolean interrupted;
    private long previous = -1, next, gaps;
    private float px, py, pz;
    private boolean closed, paused;

    public WristRecognizer(byte[] stateModel, byte[] eventModel) {
        try {
            state = new Graph(stateModel, true);
            try {
                event = new Graph(eventModel, false);
            } catch (RuntimeException | OrtException ex) {
                state.close();
                throw ex;
            }
        } catch (OrtException ex) {
            throw new IllegalStateException("Model initialization failed", ex);
        }
        reset();
    }

    public void reset() {
        history.reset();
        pendingGap = 0;
        interrupted = false;
        resetWave();
    }

    public void interrupt() {
        if (previous >= 0) interrupted = true;
    }

    private void resetWave() {
        data.reset();
        filter.reset();
        previous = -1;
        for (long[] last : ends) Arrays.fill(last, -1);
    }

    public void setWorn(Boolean worn) {
        boolean off = Boolean.FALSE.equals(worn);
        if (off != paused) reset();
        paused = off;
    }

    public long gaps() { return gaps; }

    public Result addSample(long timeNs, float ax, float ay, float az) {
        if (closed) throw new IllegalStateException("Recognizer closed");
        if (paused || timeNs <= previous || timeNs < 0) return null;
        if (!Float.isFinite(ax) || !Float.isFinite(ay) || !Float.isFinite(az)
                || timeNs > Long.MAX_VALUE - STEP_NS || Math.max(Math.abs(ax), Math.max(Math.abs(ay), Math.abs(az))) > 5000) {
            gaps++;
            reset();
            return null;
        }
        if (previous >= 0 && timeNs - previous > MAX_GAP_NS) {
            gaps++;
            pendingGap = Math.max(pendingGap, timeNs - previous);
            if (pendingGap > HISTORY_GAP_NS || !state.supportsMask()) history.reset();
            resetWave();
        }
        if (previous < 0) next = timeNs;
        Result answer = null;
        while (next <= timeNs) {
            float ratio = next == timeNs ? 1 : (float)(next - previous) / (timeNs - previous);
            if (data.accept(interpolate(px, ax, ratio), interpolate(py, ay, ratio), interpolate(pz, az, ratio)))
                answer = infer(next);
            next += STEP_NS;
        }
        previous = timeNs;
        px = ax;
        py = ay;
        pz = az;
        return answer;
    }

    private static float interpolate(float a, float b, float ratio) {
        return ratio == 1 ? b : a + ratio * (b - a);
    }

    private Result infer(long time) {
        try {
            state.put("wave", data.wave, 0);
            state.put("acc", data.acceleration, 0);
            history.prepare(state, time);
            state.scalar("phase", data.phase());
            state.scalar("fresh", data.first() ? 1 : 0);
            float[] p = state.predict(13);
            history.append(state, time);
            filter.apply(p);
            float delta = data.delta();
            float[] temporal;
            if (delta >= GATE_G) {
                event.put("wave", data.wave, 20 * 15);
                temporal = event.predict(250);
            } else {
                temporal = new float[250];
                for (int i = 0; i < 250; i += 5) temporal[i] = 1;
            }
            Result result = new Result(time, filter, delta, p, temporal, locate(temporal, time),
                    history, pendingGap, interrupted);
            pendingGap = 0;
            interrupted = false;
            return result;
        } catch (RuntimeException | OrtException ex) {
            reset();
            throw new IllegalStateException("Inference failed", ex);
        }
    }

    private List<Event> locate(float[] p, long end) {
        List<Event> list = new ArrayList<>(4);
        for (int code = 1; code <= 4; code++) {
            int index = 0;
            for (int t = 1; t < 50; t++) {
                float cmp = p[5*t+code] - p[5*index+code];
                if (cmp > 0 || (cmp == 0 && Math.abs(2*t-49) < Math.abs(2*index-49))) index = t;
            }
            float confidence = p[5*index+code];
            if (confidence < .99) continue;
            long when = end - (49 - index) * STEP_NS;
            boolean duplicate = false;
            for (int j = 0; j < 2; j++)
                if (ends[code][j] >= 0 && end - ends[code][j] <= 50 * STEP_NS
                        && Math.abs(when - peaks[code][j]) <= 25 * STEP_NS) duplicate = true;
            if (duplicate) continue;
            ends[code][1] = ends[code][0];
            peaks[code][1] = peaks[code][0];
            ends[code][0] = end;
            peaks[code][0] = when;
            list.add(new Event(code, when, confidence));
        }
        list.sort((a, b) -> Long.compare(a.timeNs, b.timeNs));
        return list;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        try {
            try { state.close(); } finally { event.close(); }
        } catch (OrtException ex) {
            throw new IllegalStateException("Session shutdown failed", ex);
        }
    }
}
