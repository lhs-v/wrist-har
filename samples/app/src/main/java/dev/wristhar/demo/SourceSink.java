package dev.wristhar.demo;

public interface SourceSink {
    void sample(long timeNs, long epochMs, float ax, float ay, float az);
    default void samples(long[] times, float[] values, int count, long anchorNs, long anchorMs) {
        for (int i = 0; i < count; i++) {
            sample(times[i], anchorMs - (anchorNs - times[i]) / 1_000_000L,
                    values[i * 3], values[i * 3 + 1], values[i * 3 + 2]);
        }
    }
    default void notice(String reason, long referenceNs) {}
    void wear(boolean worn);
    void unknownWear();
    void status(String status);
    void reset(String reason);
    default void interrupt(String reason) { reset(reason); }
    default void endSession(String reason) { reset(reason); }
}
