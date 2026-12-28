package dev.wristhar.demo;

import java.nio.ByteBuffer;

final class Wire {
    static final String LEASE = "/wrist-har/v1/lease";
    static final String STOP = "/wrist-har/v1/stop";
    static final String SAMPLES = "/wrist-har/v1/acceleration";
    static final int HEARTBEAT_MS = 4000;
    static final int LEASE_MS = 3 * HEARTBEAT_MS;
    static final int BATCH = 5;
    static final int HEADER = 9;
    static final int ROW = 28;

    private Wire() {}

    static byte[] request(long id) {
        return ByteBuffer.allocate(8).putLong(id).array();
    }

    static long session(byte[] bytes) {
        return bytes == null || bytes.length != 8 ? 0 : ByteBuffer.wrap(bytes).getLong();
    }

    static ByteBuffer encode(long session, int worn) {
        return ByteBuffer.allocate(HEADER + BATCH * ROW).putLong(session).put((byte) worn);
    }

    static ByteBuffer decode(byte[] bytes, long session) {
        if (bytes == null || bytes.length <= HEADER || bytes.length > HEADER + BATCH * ROW
                || (bytes.length - HEADER) % ROW != 0 || session == 0) return null;
        ByteBuffer in = ByteBuffer.wrap(bytes);
        if (in.getLong() != session || bytes[8] < -1 || bytes[8] > 1) return null;
        long prev = -1;
        for (int i = HEADER; i < bytes.length; i += ROW) {
            long time = in.getLong(i);
            if (time <= prev || in.getLong(i + 8) <= 0) return null;
            for (int axis = 0; axis < 3; ++axis) {
                float value = in.getFloat(i + 16 + 4 * axis);
                if (!Float.isFinite(value) || Math.abs(value) > 5000) return null;
            }
            prev = time;
        }
        return in;
    }
}
