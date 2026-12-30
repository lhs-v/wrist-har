package dev.wristhar.demo;

import dev.wristhar.sdk.WristRecognizer;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.TreeMap;

final class BatchOrder {
    static final long WAIT_MS = 2500;
    static final int LIMIT = 32;
    private record Pending(ByteBuffer rows, long deadline) {}

    private final SourceSink sink;
    private final TreeMap<Long, Pending> pending = new TreeMap<>();
    private long lastNs = -1, previousStep;
    private int wear = -1;

    BatchOrder(SourceSink sink) { this.sink = sink; }

    void clear() {
        pending.clear();
        lastNs = -1;
        previousStep = 0;
        wear = -1;
    }

    long deadline() {
        if (pending.isEmpty()) return Long.MAX_VALUE;
        long earliest = Long.MAX_VALUE;
        for (Pending batch : pending.values()) earliest = Math.min(earliest, batch.deadline());
        return earliest;
    }

    boolean receive(byte[] bytes, long session, long nowMs) {
        ByteBuffer rows = Wire.decode(bytes, session);
        if (rows == null) return false;
        int next = rows.get();
        long first = rows.getLong(rows.position());
        if (first <= lastNs || (!pending.isEmpty() && overlaps(first, end(rows)))) return false;
        if (lastNs < 0) sink.status("워치에서 수신 중");
        if (next != wear) {
            pending.clear();
            previousStep = 0;
            wear = next;
            if (wear == -1) sink.unknownWear();
            else sink.wear(wear == 1);
            send(rows);
            return true;
        }
        drain(nowMs);
        if (first <= lastNs) return false;
        if (wear == 0 || ((pending.isEmpty() || first < pending.firstKey()) && connected(rows))) {
            send(rows);
        } else {
            ByteBuffer copy = ByteBuffer.allocate(rows.remaining());
            copy.put(rows).flip();
            pending.put(first, new Pending(copy, nowMs + WAIT_MS));
        }
        drain(nowMs);
        return true;
    }

    private boolean overlaps(long first, long last) {
        Map.Entry<Long, Pending> prior = pending.floorEntry(last);
        return prior != null && end(prior.getValue().rows()) >= first;
    }

    private static long end(ByteBuffer rows) { return rows.getLong(rows.limit() - Wire.ROW); }

    private static long step(ByteBuffer rows) {
        int count = rows.remaining() / Wire.ROW;
        return count == 1 ? 0 : (end(rows) - rows.getLong(rows.position())) / (count - 1);
    }

    private boolean connected(ByteBuffer rows) {
        if (lastNs < 0) return true;
        long interval = Math.max(previousStep, step(rows));
        long gap = rows.getLong(rows.position()) - lastNs;
        return gap <= WristRecognizer.MAX_GAP_NS && (interval == 0 || gap / 3 <= interval);
    }

    void drain(long nowMs) {
        while (!pending.isEmpty()) {
            ByteBuffer first = pending.firstEntry().getValue().rows();
            if (!connected(first)) {
                if (pending.size() < LIMIT && nowMs < deadline()) return;
                sink.notice("워치 순서 대기 종료", first.getLong(first.position()));
            }
            pending.pollFirstEntry();
            send(first);
        }
    }

    private void send(ByteBuffer rows) {
        previousStep = step(rows);
        while (rows.hasRemaining()) {
            lastNs = rows.getLong();
            sink.sample(lastNs, rows.getLong(), rows.getFloat(), rows.getFloat(), rows.getFloat());
        }
    }
}
