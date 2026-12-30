package dev.wristhar.sdk;

import java.util.Arrays;

final class TimedHistory {
    private static final int WIDTH = 30, CAPACITY = 47;
    private static final long HOP_NS = 2_500_000_000L;
    private final long[] times = new long[CAPACITY];
    private final float[] bank = new float[CAPACITY * WIDTH];
    private final float[] slots = new float[CAPACITY * WIDTH], mask = new float[CAPACITY];
    private int head, size;
    int valid, span;

    void reset() {
        head = size = valid = span = 0;
    }

    void prepare(Graph graph, long timeNs) {
        Arrays.fill(mask, 0);
        Arrays.fill(slots, 0);
        valid = span = 0;
        for (int n = 1; n <= size; ++n) {
            int index = (head + CAPACITY - n) % CAPACITY;
            long age = timeNs - times[index];
            if (age > CAPACITY * HOP_NS) break;
            int back = (int)((age - 1) / HOP_NS) + 1;
            int position = CAPACITY - back;
            if (back < 1 || mask[position] != 0) throw new IllegalStateException("Invalid decision order");
            System.arraycopy(bank, index * WIDTH, slots, position * WIDTH, WIDTH);
            mask[position] = 1;
            span = back;
            ++valid;
        }
        if (graph.supportsMask()) graph.put("history_mask", mask, 0);
        else if (valid != span) throw new IllegalStateException("Sparse history requires model v2");
        graph.put("history", slots, 0);
        graph.scalar("filled", span);
    }

    void append(Graph graph, long timeNs) {
        graph.read("token", bank, head * WIDTH);
        times[head] = timeNs;
        head = (head + 1) % CAPACITY;
        size = Math.min(size + 1, CAPACITY);
    }
}
