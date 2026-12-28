package dev.wristhar.demo;

public final class Frame {
    public final long timeMs, durationMs, eventMs, completedMs;
    public final String pose, movement, event;
    public final boolean triggered;
    public final float[] probs;
    public final float deltaG, inferenceMs, eventScore;

    public Frame(long timeMs, long durationMs, long eventMs, String pose, String movement,
                 String event, boolean triggered, float[] probs, float deltaG, float inferenceMs, float eventScore) {
        this(timeMs, durationMs, eventMs, pose, movement, event, triggered, probs, deltaG,
                inferenceMs, eventScore, timeMs);
    }

    public Frame(long timeMs, long durationMs, long eventMs, String pose, String movement,
                 String event, boolean triggered, float[] probs, float deltaG, float inferenceMs, float eventScore,
                 long completedMs) {
        this.timeMs = timeMs;
        this.completedMs = completedMs;
        this.durationMs = durationMs;
        this.eventMs = eventMs;
        this.pose = pose;
        this.movement = movement;
        this.event = event;
        this.triggered = triggered;
        this.probs = probs.clone();
        this.deltaG = deltaG;
        this.inferenceMs = inferenceMs;
        this.eventScore = eventScore;
    }
}
