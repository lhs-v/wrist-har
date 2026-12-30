package dev.wristhar.demo;

import java.util.List;
import java.util.Collections;
import java.util.ArrayList;
import dev.wristhar.sdk.WristRecognizer;

public final class Snapshot {
    public final boolean running, replay, wornKnown, worn, historical, recentInput;
    public final String status, source, lastLabel;
    public final float hz;
    public final int gaps;
    public final long samples;
    public final float[] xyz;
    public final List<Frame> frames;
    private final int previousPose;
    private final float previousScore;

    public Snapshot(boolean running, boolean replay, boolean wornKnown, boolean worn, String status,
                    String source, String lastLabel, float hz, int gaps, long samples,
                    float[] xyz, List<Frame> frames) {
        this(running, replay, wornKnown, worn, status, source, lastLabel, hz, gaps, samples, xyz, frames,
                false, running && xyz.length > 0);
    }

    public Snapshot(boolean running, boolean replay, boolean wornKnown, boolean worn, String status,
                    String source, String lastLabel, float hz, int gaps, long samples,
                    float[] xyz, List<Frame> frames, boolean historical, boolean recentInput) {
        this(running, replay, wornKnown, worn, status, source, lastLabel, hz, gaps, samples, xyz, frames,
                historical, recentInput, WristRecognizer.UNKNOWN, 0);
    }

    Snapshot(boolean running, boolean replay, boolean wornKnown, boolean worn, String status,
             String source, String lastLabel, float hz, int gaps, long samples,
             float[] xyz, List<Frame> frames, boolean historical, boolean recentInput, int previousPose, float previousScore) {
        this.previousPose = previousPose;
        this.previousScore = previousScore;
        this.historical = historical;
        this.recentInput = recentInput;
        this.running = running;
        this.replay = replay;
        this.wornKnown = wornKnown;
        this.worn = worn;
        this.status = status;
        this.source = source;
        this.lastLabel = lastLabel;
        this.hz = hz;
        this.gaps = gaps;
        this.samples = samples;
        this.xyz = xyz.clone();
        this.frames = Collections.unmodifiableList(new ArrayList<>(frames));
    }

    float priorReliability(long now) {
        if (replay || !running || (wornKnown && !worn) || frames.isEmpty()) return 0;
        return WristRecognizer.carryReliability(previousPose, previousScore, now - frames.get(frames.size()-1).timeMs);
    }

    long timelineEnd(long now) {
        long latest = frames.isEmpty() ? 0 : frames.get(frames.size()-1).timeMs;
        return running && !replay ? Math.max(now, latest) : latest;
    }
}
