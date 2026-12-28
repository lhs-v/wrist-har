package dev.wristhar.demo;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public final class DeliveryStateTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void suppressesLateBatchesUntilCurrentDecision() {
        DeliveryState state = new DeliveryState();
        assertFalse(state.timeout(7000));
        assertTrue(state.timeout(7001));
        assertFalse(state.timeout(12000));
        assertFalse(state.onDecision(9800));
        assertTrue(state.stale());
        assertTrue(state.onDecision(1200));
        assertFalse(state.stale());
        assertTrue(state.onDecision(8000));
        state.reset();
        assertFalse(state.stale());
    }

    @Test public void delayAndSensorGapAreDistinct() throws Exception {
        File dir = directory.newFolder();
        Journal log = new Journal(dir, false);
        log.diagnostic(8100, "delayed", "지연", 100000000, -1, 8000, 0);
        log.diagnostic(8400, "reset", "입력,공백", 100000000, 400000000, 8300, 1);
        List<String> rows = Files.readAllLines(new File(dir, "live-diagnostics.csv").toPath());
        assertEquals(3, rows.size());
        assertEquals("8100,delayed,지연,100000000,-1,8000,0", rows.get(1));
        assertEquals("8400,reset,입력 공백,100000000,400000000,8300,1", rows.get(2));
    }
}
