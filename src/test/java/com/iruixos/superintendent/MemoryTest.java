package com.iruixos.superintendent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import jdk.jfr.FlightRecorder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MemoryTest {
    private static MemoryReport sample() {
        var rows = new ArrayList<MemoryReport.Row>();
        for (int i = 0; i < 9; i++)
            rows.add(new MemoryReport.Row("Test" + i, -1, i * 1024L, i, 0, 0, 0, ""));
        rows.add(new MemoryReport.Row("Busy", 1048576, 655360, 10, 2, 37, 512, "example.Bus.tick"));
        return new MemoryReport(Instant.EPOCH, 10, rows, 100, 0, 0, 0, 0, false);
    }

    @Test void ranksRatesAndPaginatesWithoutShowingMissingDataAsZero() {
        var report = sample();
        assertTrue(report.lines(1).stream().anyMatch(s -> s.contains("Busy | 1.00 MiB | 64.0 KiB/s")));
        assertTrue(report.lines(2).stream().anyMatch(s -> s.contains("Test0 | n/a | unsampled")));
        assertTrue(report.lines(Integer.MAX_VALUE).getFirst().contains("1 to 2"));
        assertTrue(report.trend(4).contains("4 online at start | 0 collections | post-GC low n/a"));
    }

    @Test void distinguishesAnAllocationSiteFromTheRetainer() {
        var report = sample();
        assertTrue(report.detail("bUsY").stream().anyMatch(s -> s.contains("example.Bus.tick")));
        assertTrue(report.detail("Test1").getLast().contains("miss retained objects"));
        assertTrue(report.detail("absent").getFirst().contains("absent"));
    }

    @Test void realRecordingEndsEarlyAndDeletesTemporaryFile(@TempDir Path dir) throws Exception {
        var report = MemoryCapture.run(Map.of("Fixture", MemoryTest.class), 30, dir, new CountDownLatch(0));
        assertEquals(1, report.rows().size());
        assertFalse(report.incomplete());
        assertTrue(report.rows().getFirst().metadata() > 0);
        assertTrue(report.seconds() < 30);
        try (var files = Files.list(dir)) { assertEquals(0, files.count()); }
    }

    @Test void sharedLoadersAreNotDoubleCounted(@TempDir Path dir) throws Exception {
        var report = MemoryCapture.run(Map.of("One", MemoryTest.class, "Two", MemoryReport.class),
                1, dir, new CountDownLatch(0));
        assertTrue(report.incomplete());
        assertEquals(List.of(-1L, -1L), report.rows().stream().map(MemoryReport.Row::metadata).toList());
        assertTrue(report.detail("Two").stream().anyMatch(line -> line.contains("Partial recording")));
        assertTrue(report.lines(1).stream().anyMatch(line -> line.contains("Partial recording")));
        assertTrue(report.trend(1).contains("partial"));
    }

    @Test void interruptDuringRecordingLeavesNoFileOrActiveRecording(@TempDir Path dir) throws Exception {
        var before = FlightRecorder.getFlightRecorder().getRecordings();
        var cancelled = new CountDownLatch(1) {
            @Override public boolean await(long time, TimeUnit unit) throws InterruptedException {
                try (var files = Files.list(dir)) {
                    assertEquals(0, files.count(), "Do not create a dump during the sampling window");
                } catch (java.io.IOException error) {
                    throw new AssertionError(error);
                }
                throw new InterruptedException("shutdown");
            }
        };
        assertThrows(InterruptedException.class, () ->
                MemoryCapture.run(Map.of("Fixture", MemoryTest.class), 30, dir, cancelled));
        assertEquals(before, FlightRecorder.getFlightRecorder().getRecordings());
        try (var files = Files.list(dir)) { assertEquals(0, files.count()); }
    }

    @Test void failedOutputDoesNotOverwriteExistingDataOrLeaveJfrRunning(@TempDir Path dir) throws Exception {
        Path file = Files.writeString(dir.resolve("occupied"), "preserve");
        var before = FlightRecorder.getFlightRecorder().getRecordings();
        assertThrows(java.io.IOException.class, () ->
                MemoryCapture.run(Map.of("Fixture", MemoryTest.class), 30, file, new CountDownLatch(0)));
        assertEquals("preserve", Files.readString(file));
        assertEquals(before, FlightRecorder.getFlightRecorder().getRecordings());
    }

    @Test void zeroLengthSamplesUseAnExplicitSubsecondLabelAndFiniteRates() {
        var report = new MemoryReport(Instant.EPOCH, .001, sample().rows(), 0, 0, 0, 0, 0, false);
        assertTrue(report.lines(1).getFirst().contains("<1s"));
        assertTrue(report.detail("Busy").get(1).contains("<1s"));
        assertTrue(report.trend(0).contains("<1s"));
        assertThrows(UnsupportedOperationException.class, () -> report.rows().clear());
    }
}
