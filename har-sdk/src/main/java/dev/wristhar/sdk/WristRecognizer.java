package dev.wristhar.sdk;

import ai.onnxruntime.OrtException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class WristRecognizer implements AutoCloseable {
    public static final long STEP_NS = 100_000_000L;
    public static final long MAX_GAP_NS = 250_000_000L;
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
        public final float deltaG;
        public final boolean triggered;
        public final float[] probabilities, scores, temporal;
        public final List<Event> events;
        Result(long time, TemporalFilter filter, float delta, float[] p, float[] timeline, List<Event> events) {
            timeNs = time;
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
    private final float[] tokens = new float[47*30];
    private final long[][] ends = new long[5][2], peaks = new long[5][2];
    private int filled;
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
        data.reset();
        filter.reset();
        filled = 0;
        previous = -1;
        Arrays.fill(tokens, 0);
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
            reset();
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
            state.put("history", tokens, 0);
            state.scalar("phase", data.phase());
            state.scalar("filled", filled);
            state.scalar("fresh", data.first() ? 1 : 0);
            float[] p = state.predict(13);
            System.arraycopy(tokens, 30, tokens, 0, tokens.length - 30);
            state.read("token", tokens, tokens.length - 30);
            filled = Math.min(47, filled + 1);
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
            return new Result(time, filter, delta, p, temporal, locate(temporal, time));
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
