package dev.wristhar.sdk;

import java.util.Arrays;

final class TemporalFilter {
    private final Tracker pose = new Tracker(.997, .5, .97, 3);
    private final Tracker motion = new Tracker(.65, .88, .62, 1);
    private double walking, vehicle;
    private boolean initial = true;
    final float[] scores = new float[13];

    void reset() {
        pose.reset();
        motion.reset();
        initial = true;
        walking = vehicle = 0;
    }

    int pose() { return pose.value; }
    int movement() { return motion.value; }

    void apply(float[] p) {
        walking = p[9] > .45 ? 0 : Math.max(.78 * walking, Math.min(1, Math.max(0, (p[4] - .58) / .27)));
        vehicle = initial ? p[7] : .91 * vehicle + .09 * p[7];
        scores[7] = (float)vehicle;
        scores[6] = 1 - scores[7];
        System.arraycopy(p, 8, scores, 8, 5);
        motion.observe(3, p, scores, true, 0);
        pose.observe(0, p, scores, initial, .4 * walking);
        if (motion.value == 1) {
            pose.value = 0;
            pose.age = 0;
        }
        initial = false;
    }

    private static final class Tracker {
        final double persistence, exponent, cutoff;
        final int retain;
        final double[] prior = new double[3], posterior = new double[3];
        final double[][] kernel = new double[3][3];
        int value, age;

        Tracker(double persistence, double exponent, double cutoff, int retain) {
            this.persistence = persistence;
            this.exponent = exponent;
            this.cutoff = cutoff;
            this.retain = retain;
            reset();
        }

        void reset() {
            Arrays.fill(prior, 1.0 / 3);
            age = 0;
            value = -1;
        }

        void shift(int from, int to, float evidence) {
            double weight = Math.max(0, evidence - .25);
            for (int k = 0; k < 3; k++) kernel[from][k] *= 1 - weight;
            kernel[from][to] += weight;
        }

        void observe(int base, float[] input, float[] out, boolean fixed, double boost) {
            for (int i = 0; i < 3; i++) {
                Arrays.fill(kernel[i], (1 - persistence) / 3);
                kernel[i][i] += persistence;
            }
            if (!fixed) {
                shift(0, 1, input[9]);
                shift(1, 0, input[10]);
                shift(1, 2, input[11]);
                shift(2, 1, input[12]);
            }
            double mass = 0;
            for (int j = 0; j < 3; j++) {
                double expected = 0;
                for (int i = 0; i < 3; i++) expected += kernel[i][j] * prior[i];
                float observation = (float)Math.pow(input[base + j] + .002, exponent);
                if (j == 0) observation *= 1 + boost;
                posterior[j] = observation * expected;
                mass += posterior[j];
            }
            int winner = 0;
            for (int j = 0; j < 3; j++) {
                prior[j] = posterior[j] / mass;
                out[base+j] = .8f * (float)prior[j] + .2f * input[base+j];
                if (out[base+j] > out[base+winner]) winner = j;
            }
            if (out[base+winner] >= cutoff - (value == winner ? .09 : 0)) {
                value = winner;
                age = 0;
            } else if (age < retain) {
                age++;
            } else {
                value = -1;
            }
        }
    }
}
