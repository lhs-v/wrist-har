package dev.wristhar.sdk;

import java.util.Arrays;

final class FeatureBuffer {
    static final float G = 9.80665f;
    private static final double DECAY = Math.exp(-0.125);
    private final float[][] rows = new float[70][15];
    private final double[] up = new double[3], sum = new double[3];
    private int cursor;
    private long count;
    final float[] wave = new float[1050], acceleration = new float[150];

    void reset() {
        Arrays.fill(up, 0);
        Arrays.fill(sum, 0);
        for (float[] row : rows) Arrays.fill(row, 0);
        count = cursor = 0;
    }

    private static float clip(double x) { return (float)Math.max(-5, Math.min(5, x)); }

    boolean accept(float x, float y, float z) {
        float[] r = rows[cursor];
        float[] expired = rows[(cursor + 20) % 70];
        float[] prior = rows[(cursor + 69) % 70];
        r[0] = x / G;
        r[1] = y / G;
        r[2] = z / G;
        double norm2 = 0;
        for (int axis = 0; axis < 3; axis++) {
            float v = r[axis];
            sum[axis] += v;
            if (count >= 50) sum[axis] -= expired[axis];
            r[axis + 3] = clip(4 * (v - sum[axis] / Math.min(count + 1, 50)));
            r[axis + 6] = count == 0 ? 0 : clip(3 * (v - prior[axis]));
            norm2 += v * v;
        }
        double norm = Math.sqrt(norm2);
        r[9] = clip(5 * (norm - 1));
        double length = 0;
        for (int i = 0; i < 3; i++) {
            up[i] = DECAY * up[i] + (1 - DECAY) * r[i] / Math.max(1e-8, norm);
            length += up[i] * up[i];
        }
        length = Math.max(1e-10, Math.sqrt(length));
        double projection = 0;
        for (int i = 0; i < 3; i++) {
            up[i] /= length;
            r[10 + i] = (float)up[i];
            projection += up[i] * r[i];
        }
        r[13] = clip(4 * (projection - 1));
        double planar = 0;
        for (int i = 0; i < 3; i++) {
            double h = r[i] - up[i] * projection;
            planar += h * h;
        }
        r[14] = clip(4 * Math.sqrt(planar));
        cursor = (cursor + 1) % 70;
        count++;
        if (count < 50 || count % 25 != 0) return false;
        for (int i = 0; i < rows.length; i++) {
            float[] row = rows[(cursor + i) % 70];
            if (i >= 20) System.arraycopy(row, 0, acceleration, 3 * (i - 20), 3);
            for (int j = 0; j < 15; j++) wave[15 * i + j] = clip(row[j]);
        }
        return true;
    }

    int phase() { return (int)((50 - count) & 3); }
    boolean first() { return count == 50; }

    float delta() {
        double squared = 0;
        for (int i = 0; i < 3; i++) {
            double difference = 0;
            for (int j = 0; j < 10; j++) difference += wave[(20+j)*15+i] - wave[(60+j)*15+i];
            squared += difference * difference;
        }
        return (float)(Math.sqrt(squared) / 10);
    }
}
