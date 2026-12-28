package com.iruixos.superintendent;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TickWindowTest {
    @Test void invalidDurationsPauseAdmissionWithoutCorruptingStatus() {
        var ticks = new TickWindow();
        for (double invalid : new double[]{-1, Double.NaN, Double.POSITIVE_INFINITY}) {
            for (int i = 0; i < 20; i++) ticks.record(10);
            assertTrue(ticks.ready());
            var last = ticks.summarize();
            ticks.record(invalid);
            assertFalse(ticks.ready());
            assertEquals(last, ticks.summarize());
        }
    }

    @Test void requiresConsecutiveRecoveryTicksAfterWarmupAndPressure() {
        TickWindow ticks = new TickWindow();
        assertFalse(ticks.ready());
        for (int i = 0; i < 19; i++) ticks.record(40);
        assertFalse(ticks.ready());
        ticks.record(41);
        for (int i = 0; i < 19; i++) ticks.record(40);
        assertFalse(ticks.ready());
        ticks.record(40);
        assertTrue(ticks.ready());
        ticks.record(44.9);
        assertTrue(ticks.ready());
        ticks.record(45);
        assertFalse(ticks.ready());
        for (int i = 0; i < 20; i++) ticks.record(40);
        assertTrue(ticks.ready());
    }

    @Test void statusSummarizesOnlyTheLatestTwoHundredTicks() {
        TickWindow ticks = new TickWindow();
        assertEquals(new TickWindow.Summary(0, 0, 0, 0), ticks.summarize());
        ticks.record(400);
        ticks.record(50);
        for (int i = 1; i <= 197; i++) ticks.record(10);
        ticks.record(51);
        ticks.record(72);
        // Last 200 include the exact budget, 197 fast ticks and two slow ticks.
        assertEquals(new TickWindow.Summary(200, 50, 72, 2), ticks.summarize());
        ticks.record(1);
        assertEquals(new TickWindow.Summary(200, 10, 72, 2), ticks.summarize());
    }
}
