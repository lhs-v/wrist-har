package dev.wristhar.validation;

import dev.wristhar.sdk.WristRecognizer;
import dev.wristhar.sdk.WristRecognizer.Result;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

public final class VerifyStream {
    private static final Path DATA = Path.of("validation");
    private static final long TICK = 100_000_000L;
    private static final double EPSILON = 1e-4;
    private final WristRecognizer model;
    private final boolean[] seen = new boolean[5];
    private final long[] elapsed = new long[71];
    private double stateError;
    private double eventError;
    private double deltaError;
    private int windows;
    private int events;
    private int calls;

    private VerifyStream(WristRecognizer model) {
        this.model = model;
    }

    private static void require(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }

    private static String[] next(BufferedReader file, int count) throws IOException {
        String row = file.readLine();
        require(row != null, "Missing reference row");
        String[] fields = row.split(",", -1);
        require(fields.length == count, "Wrong reference width");
        return fields;
    }

    private static double error(float[] actual, String[] expected, int start, int count) {
        require(actual.length == count, "Tensor size");
        double max = 0;
        for (int i = 0; i < count; ++i) {
            max = Math.max(max, Math.abs(actual[i] - Double.parseDouble(expected[start + i])));
        }
        return max;
    }

    private void checkWindow(Result result, long ns, String[] expected, String[] filtered) {
        String location = " at " + ns;
        require(result != null, "Missed result" + location);
        require(ns == result.timeNs && ns == Long.parseLong(expected[0])
                && ns == Long.parseLong(filtered[0]), "Timestamp" + location);
        require(result.triggered == expected[2].equals("1"), "Gate" + location);
        if (result.triggered) ++calls;
        deltaError = Math.max(deltaError, Math.abs(result.deltaG - Double.parseDouble(expected[1])));
        stateError = Math.max(stateError, error(result.probabilities, expected, 3, 13));
        eventError = Math.max(eventError, error(result.temporal, expected, 16, 250));
        require(stateError <= EPSILON, "State error " + stateError + location);
        require(eventError <= EPSILON, "Event error " + eventError + location);
        require(deltaError <= 2e-6, "Gate input error " + deltaError + location);
        require(result.pose == Integer.parseInt(filtered[1]), "Filtered pose" + location);
        require(result.movement == Integer.parseInt(filtered[2]), "Filtered movement" + location);
        for (float value : result.scores) require(Float.isFinite(value), "Invalid filter score" + location);
        for (WristRecognizer.Event e : result.events) {
            require(result.triggered, "Event on closed gate" + location);
            require(e.code >= 1 && e.code <= 4, "Invalid direction" + location);
            require(e.confidence >= 0.99f && e.confidence <= 1.0f, "Invalid confidence" + location);
            require(e.timeNs >= ns - 50 * TICK && e.timeNs <= ns, "Event outside window" + location);
            int peak = 0;
            for (int k = 1; k < 50; ++k) {
                if (result.temporal[5 * k + e.code] > result.temporal[5 * peak + e.code]) peak = k;
            }
            require(Math.abs(result.temporal[5 * peak + e.code] - e.confidence) <= EPSILON,
                    "Wrong event peak" + location);
            require(e.timeNs == ns - (49 - peak) * TICK, "Event timestamp shifted" + location);
            seen[e.code] = true;
            ++events;
        }
    }

    private void replay() throws Exception {
        model.reset();
        model.setWorn(true);
        try (BufferedReader source = Files.newBufferedReader(DATA.resolve("samples.csv"));
             BufferedReader expected = Files.newBufferedReader(DATA.resolve("expected.csv"));
             BufferedReader filtered = Files.newBufferedReader(DATA.resolve("filtered.csv"))) {
            next(source, 4);
            next(expected, 266);
            next(filtered, 3);
            for (int i = 1; i <= 1800; ++i) {
                String[] row = next(source, 4);
                long now = Long.parseLong(row[0]);
                float x = Float.parseFloat(row[1]);
                float y = Float.parseFloat(row[2]);
                float z = Float.parseFloat(row[3]);
                long started = System.nanoTime();
                Result result = model.addSample(now, x, y, z);
                long cost = System.nanoTime() - started;
                if (i < 50 || i % 25 != 0) {
                    require(result == null, "Unexpected output after " + i + " samples");
                } else {
                    elapsed[windows++] = cost;
                    checkWindow(result, now, next(expected, 266), next(filtered, 3));
                }
            }
            require(source.readLine() == null && expected.readLine() == null && filtered.readLine() == null,
                    "Unexpected trailing rows");
        }
        require(windows == 71 && calls == 41 && events == 6, "Incorrect window, gate or event count");
        for (int i = 1; i <= 4; ++i) require(seen[i], "Missing event direction " + i);
    }

    private Result stationary(long tick) throws Exception {
        return model.addSample(tick * TICK, 0f, 0f, 9.80665f);
    }

    private void noOutput(long start, int count) throws Exception {
        for (int i = 0; i < count; ++i) require(stationary(start + i) == null, "Premature output at " + (start + i));
    }

    private void diagnostics() throws Exception {
        model.reset();
        model.setWorn(null);
        noOutput(10000, 49);
        require(stationary(10049) != null, "Unknown wear must permit inference");
        require(stationary(10049) == null && stationary(10048) == null, "Disordered timestamp");
        noOutput(10050, 24);
        require(stationary(10074) != null, "Disordered samples advanced history");
        long before = model.gaps();
        noOutput(10078, 49);
        require(model.gaps() == before + 1, "Gap counter");
        require(stationary(10127) != null, "Recovery after gap");
        model.setWorn(false);
        noOutput(10128, 100);
        model.setWorn(true);
        noOutput(10228, 49);
        require(stationary(10277) != null, "Resume after wear");
        model.reset();
        noOutput(10278, 49);
        require(model.addSample(10327 * TICK, Float.NaN, 0f, 0f) == null, "NaN must be ignored");
        noOutput(10328, 49);
        require(stationary(10377) != null, "Resume after NaN");
        require(model.addSample(10378 * TICK, 0f, 0f, Float.POSITIVE_INFINITY) == null,
                "Infinity must be ignored");
        noOutput(10379, 49);
        require(stationary(10428) != null, "Resume after infinity");
        model.reset();
        long exact = model.gaps();
        long epoch = 11000 * TICK;
        int updates = 0;
        for (int k = 0; k <= 249; ++k) {
            Result value = model.addSample(epoch + k * 40_000_000L, 0, 0, 9.80665f);
            if (value == null) continue;
            require(value.timeNs == epoch + (49 + 25 * updates) * TICK, "25 Hz resampling clock");
            require(!value.triggered && value.events.isEmpty(), "Spurious trigger at rest");
            ++updates;
        }
        require(updates == 3 && exact == model.gaps(), "Incorrect number of resampled windows");
        model.reset();
        noOutput(12000, 48);
        require(stationary(12049) != null && model.gaps() == exact, "200 ms interval should interpolate");
    }

    private void report() {
        Arrays.sort(elapsed);
        System.out.printf(Locale.ROOT,
                "PASS  %d windows, %d gate calls, %d events, all directions, all filtered labels%n",
                windows, calls, events);
        System.out.printf(Locale.ROOT, "Max absolute error   delta=%.3g g  state=%.3g  event=%.3g%n",
                deltaError, stateError, eventError);
        System.out.printf(Locale.ROOT, "Desktop JVM per update   p50=%.4f ms  p95=%.4f ms%n",
                elapsed[windows / 2] / 1e6, elapsed[(int) Math.ceil(windows * 0.95) - 1] / 1e6);
        System.out.println("PASS  25 Hz resampling, gap recovery, reordering, wear, reset and nonfinite inputs");
    }

    private void gaps() throws Exception {
        model.reset();
        noOutput(0, 49);
        require(stationary(49).historyWindows == 1, "First history");
        model.interrupt();
        noOutput(50, 24);
        Result adjacent = stationary(74);
        require(adjacent.interrupted && adjacent.gapNs == 0 && adjacent.historyWindows == 2,
                "A notice without lost samples broke the stream");
        model.interrupt();
        model.interrupt();
        noOutput(100, 49);
        Result recovered = stationary(149);
        require(recovered.gapNs == 26 * TICK && recovered.historyWindows == 3 && recovered.missingWindows == 2,
                "The skipped time must be masked");
        require(recovered.events.isEmpty() && !recovered.triggered, "No invented transition across loss");
        noOutput(150, 24);
        Result next = stationary(174);
        require(next.historyWindows == 4 && next.missingWindows == 2 && next.gapNs == 0 && !next.interrupted,
                "History after recovery");
        Result full = null;
        for (int i = 175; i <= 1349; i++) full = stationary(i);
        require(full != null && full.historyWindows == 48 && full.missingWindows == 0, "Old gap did not age out");
        noOutput(1449, 49);
        Result limit = stationary(1498);
        require(limit.gapNs == WristRecognizer.HISTORY_GAP_NS && limit.historyWindows == 43
                && limit.missingWindows == 5, "10 second limit or timestamp expiry");
        noOutput(1599, 49);
        Result cold = stationary(1648);
        require(cold.historyWindows == 1 && cold.missingWindows == 0 && cold.gapNs == 101 * TICK,
                "Long outage reused previous features");
        model.interrupt();
        model.setWorn(false);
        model.setWorn(true);
        noOutput(1649, 49);
        Result wear = stationary(1698);
        require(wear.historyWindows == 1 && !wear.interrupted && wear.gapNs == 0, "Wear boundary leaked");
        require(WristRecognizer.carryReliability(1, .99f, 10000) >= WristRecognizer.MIN_CARRY
                && WristRecognizer.carryReliability(1, .99f, 10001) == 0
                && WristRecognizer.carryReliability(2, .999f, 1) == 0
                && WristRecognizer.carryReliability(-1, .999f, 1) == 0
                && WristRecognizer.carryReliability(0, .95f, 5000) < WristRecognizer.MIN_CARRY
                && WristRecognizer.carryReliability(0, .99f, 2500) > WristRecognizer.carryReliability(0, .99f, 2501),
                "Prior display eligibility");
        System.out.println("PASS  notice, masked time slots, expiry, 10s boundary, wear isolation, prior reliability");
    }

    public static void main(String[] args) throws Exception {
        byte[] state = Files.readAllBytes(Path.of("models", "state_model.onnx"));
        byte[] event = Files.readAllBytes(Path.of("models", "transition_model.onnx"));
        try (WristRecognizer recognizer = new WristRecognizer(state, event)) {
            VerifyStream tests = new VerifyStream(recognizer);
            tests.replay();
            tests.diagnostics();
            tests.gaps();
            tests.report();
        }
    }
}
