package dev.wristhar.demo;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public final class BatchOrderTest implements SourceSink {
    private final List<Long> samples = new ArrayList<>();
    private final List<Integer> wear = new ArrayList<>();
    private final List<Long> expired = new ArrayList<>();
    private final BatchOrder order = new BatchOrder(this);

    @Override public void sample(long ns, long ms, float x, float y, float z) {
        assertEquals(ns / 1_000_000L + 10, ms);
        assertEquals(1f, x, 0);
        assertEquals(2f, y, 0);
        assertEquals(3f, z, 0);
        if (!samples.isEmpty()) assertTrue(samples.get(samples.size() - 1) < ns);
        samples.add(ns);
    }

    @Override public void status(String status) {}
    @Override public void reset(String reason) { fail(reason); }
    @Override public void notice(String reason, long ns) { expired.add(ns); }
    @Override public void wear(boolean value) { wear.add(value ? 1 : 0); }
    @Override public void unknownWear() { wear.add(-1); }

    private static byte[] batch(long firstMs, int interval, int wear) {
        ByteBuffer data = Wire.encode(123, wear);
        for (int i = 0; i < Wire.BATCH; i++) {
            long ms = firstMs + (long) i * interval;
            data.putLong(ms * 1_000_000L).putLong(ms + 10).putFloat(1).putFloat(2).putFloat(3);
        }
        return data.array();
    }

    @Test public void inOrderIsImmediateAndPreservesMeasurementTimes() {
        assertTrue(order.receive(batch(0, 100, 1), 123, 0));
        assertTrue(order.receive(batch(500, 100, 1), 123, 500));
        assertTrue(order.receive(batch(1000, 40, 1), 123, 5000));
        assertEquals(15, samples.size());
        assertEquals(Long.MAX_VALUE, order.deadline());
        assertEquals(Arrays.asList(1), wear);
        assertTrue(expired.isEmpty());
    }

    @Test public void missingPacketsCanReturnInReverseWithoutExtendingDeadline() {
        assertTrue(order.receive(batch(0, 100, 1), 123, 0));
        byte[] latest = batch(1500, 100, 1);
        assertTrue(order.receive(latest, 123, 800));
        Arrays.fill(latest, (byte) 0);
        assertTrue(order.receive(batch(1000, 100, 1), 123, 1600));
        assertEquals(3300L, order.deadline());
        assertEquals(5, samples.size());
        assertTrue(order.receive(batch(500, 100, 1), 123, 3299));
        assertEquals(20, samples.size());
        for (int i = 0; i < 20; i++) assertEquals(i * 100_000_000L, (long) samples.get(i));
        assertEquals(Long.MAX_VALUE, order.deadline());
        assertEquals(Arrays.asList(1), wear);
        assertTrue(expired.isEmpty());
    }

    @Test public void missingBatchAt25HzIsDetectedBelowSdkResetThreshold() {
        order.receive(batch(0, 40, -1), 123, 0);
        order.receive(batch(400, 40, -1), 123, 400);
        assertEquals(5, samples.size());
        order.receive(batch(200, 40, -1), 123, 460);
        assertEquals(15, samples.size());
        assertTrue(expired.isEmpty());
    }

    @Test public void deadlineReleasesOnlyMeasuredSamplesAndIgnoresLateDuplicate() {
        order.receive(batch(0, 100, 1), 123, 0);
        order.receive(batch(1000, 100, 1), 123, 1000);
        order.receive(batch(1500, 100, 1), 123, 1500);
        order.drain(3499);
        assertEquals(5, samples.size());
        order.drain(3500);
        assertEquals(15, samples.size());
        assertEquals(1_000_000_000L, (long) samples.get(5));
        assertEquals(Arrays.asList(1_000_000_000L), expired);
        assertFalse(order.receive(batch(500, 100, 1), 123, 3501));
        assertEquals(Long.MAX_VALUE, order.deadline());
    }

    @Test public void offWristInvalidatesHeldPacketsImmediately() {
        order.receive(batch(0, 100, 1), 123, 0);
        order.receive(batch(1000, 100, 1), 123, 1000);
        order.receive(batch(1500, 100, 0), 123, 1500);
        assertEquals(Arrays.asList(1, 0), wear);
        assertEquals(Long.MAX_VALUE, order.deadline());
        assertFalse(order.receive(batch(500, 100, 1), 123, 1600));
        order.receive(batch(2500, 100, 1), 123, 2000);
        assertEquals(Arrays.asList(1, 0, 1), wear);
        assertEquals(15, samples.size());
        assertEquals(1_500_000_000L, (long) samples.get(5));
    }

    @Test public void malformedStaleAndOverlappingPacketsDoNotDisplaceHeldData() {
        order.receive(batch(0, 100, 1), 123, 0);
        order.receive(batch(1000, 100, 1), 123, 1000);
        assertFalse(order.receive(batch(1000, 100, 1), 123, 1010));
        assertFalse(order.receive(batch(1000, 100, 0), 123, 1011));
        assertFalse(order.receive(batch(900, 100, 1), 123, 1020));
        assertFalse(order.receive(batch(1100, 100, 1), 123, 1030));
        assertFalse(order.receive(batch(1500, 100, 0), 777, 1040));
        byte[] invalid = batch(500, 100, 0);
        ByteBuffer.wrap(invalid).putFloat(Wire.HEADER + 16, Float.NaN);
        assertFalse(order.receive(invalid, 123, 1050));
        assertEquals(3500, order.deadline());
        assertEquals(Arrays.asList(1), wear);
        order.receive(batch(500, 100, 1), 123, 1060);
        assertEquals(15, samples.size());
    }

    @Test public void sessionBoundaryCancelsOldTimeoutAndAcceptsNewOrigin() {
        order.receive(batch(5000, 100, 1), 123, 0);
        order.receive(batch(6000, 100, 1), 123, 1000);
        order.clear();
        samples.clear();
        order.drain(5000);
        assertTrue(samples.isEmpty());
        assertTrue(expired.isEmpty());
        assertEquals(Long.MAX_VALUE, order.deadline());
        order.receive(batch(0, 100, 1), 123, 5001);
        assertEquals(Arrays.asList(1, 1), wear);
        assertEquals(5, samples.size());
    }

    @Test public void capacityForcesProgressWhenClockDoesNotAdvance() {
        order.receive(batch(0, 100, 1), 123, 0);
        for (int i = 0; i < BatchOrder.LIMIT; i++)
            order.receive(batch(1000 + i * 500L, 100, 1), 123, 0);
        assertEquals((BatchOrder.LIMIT + 1) * Wire.BATCH, samples.size());
        assertEquals(Arrays.asList(1_000_000_000L), expired);
        assertEquals(Long.MAX_VALUE, order.deadline());
    }
}
