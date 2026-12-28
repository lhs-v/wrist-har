package dev.wristhar.demo;

final class DeliveryState {
    private static final long LIMIT_MS = 7000;
    private boolean stale;

    boolean timeout(long quietMs) {
        if (stale || quietMs <= LIMIT_MS) return false;
        stale = true;
        return true;
    }

    boolean onDecision(long ageMs) {
        boolean previous = stale;
        stale = ageMs > LIMIT_MS;
        return stale != previous;
    }

    boolean stale() { return stale; }
    void reset() { stale = false; }
}
