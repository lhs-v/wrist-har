package dev.wristhar.demo;

import java.util.List;
import java.util.Collections;
import java.util.ArrayList;

public final class Snapshot {
    public final boolean running, replay, wornKnown, worn, historical, recentInput;
    public final String status, source, lastLabel;
    public final float hz;
    public final int gaps;
    public final long samples;
    public final float[] xyz;
    public final List<Frame> frames;

    public Snapshot(boolean running, boolean replay, boolean wornKnown, boolean worn, String status,
                    String source, String lastLabel, float hz, int gaps, long samples,
                    float[] xyz, List<Frame> frames) {
        this(running, replay, wornKnown, worn, status, source, lastLabel, hz, gaps, samples, xyz, frames,
                false, running && xyz.length > 0);
    }

    public Snapshot(boolean running, boolean replay, boolean wornKnown, boolean worn, String status,
                    String source, String lastLabel, float hz, int gaps, long samples,
                    float[] xyz, List<Frame> frames, boolean historical, boolean recentInput) {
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
}
