package dev.wristhar.demo;

public interface SourceSink {
    void sample(long timeNs, long epochMs, float ax, float ay, float az);
    void wear(boolean worn);
    void unknownWear();
    void status(String status);
    void reset(String reason);
}
