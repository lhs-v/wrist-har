package dev.wristhar.demo;

import dev.wristhar.sdk.WristRecognizer;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

public final class ContinuityTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    private static Snapshot previous(boolean on, int pose, float score) {
        Frame f = new Frame(10_000L, 0, 0, "앉기", "비이동", "", false, new float[13], 0, 1, 0);
        return new Snapshot(true, false, true, on, "", "", "", 0, 1, 50, new float[0],
                Collections.singletonList(f), true, false, pose, score);
    }

    @Test public void estimatesCannotRenewTheLastDecisionOrCrossWearBoundaries() {
        Snapshot gap = previous(true, WristRecognizer.SEATED, .99f);
        assertTrue(gap.priorReliability(12_501) >= WristRecognizer.MIN_CARRY);
        assertTrue(gap.priorReliability(20_000) >= WristRecognizer.MIN_CARRY);
        assertEquals(0, gap.priorReliability(20_001), 0);
        assertEquals(0, gap.priorReliability(9_999), 0);
        assertEquals(0, previous(false, WristRecognizer.SEATED, .99f).priorReliability(14_000), 0);
        assertEquals(0, previous(true, WristRecognizer.UNKNOWN, .99f).priorReliability(14_000), 0);
        assertEquals(1, gap.frames.size());
        assertEquals(10_000L, gap.frames.get(0).timeMs);
        assertEquals(72_000L, gap.timelineEnd(72_000L));
    }

    @Test public void priorLogDoesNotMakePredictionsEventsOrLabels() throws IOException {
        File dir = temp.newFolder();
        Journal journal = new Journal(dir, false);
        journal.prior(11_000, 10_000, WristRecognizer.SEATED, .92f);
        journal.prior(14_000, 10_000, WristRecognizer.UNKNOWN, 0);
        assertArrayEquals(new String[]{"live-prior.csv"}, dir.list());
        List<String> rows = Files.readAllLines(new File(dir, "live-prior.csv").toPath());
        assertEquals(3, rows.size());
        assertEquals("11000,10000,1,0.92", rows.get(1));
        assertEquals("14000,10000,-1,0.0", rows.get(2));
    }
}
