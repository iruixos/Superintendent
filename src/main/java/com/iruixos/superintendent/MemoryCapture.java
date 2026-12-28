package com.iruixos.superintendent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.Name;
import jdk.jfr.Recording;
import jdk.jfr.StackTrace;
import jdk.jfr.consumer.EventStream;
import jdk.jfr.consumer.RecordedClassLoader;
import jdk.jfr.consumer.RecordedEvent;

/** Capture and consume on one worker. The normal path makes one filtered, ordered pass. */
final class MemoryCapture {
    private static final String MARKER = "superintendent.PluginLoader";
    private static final Totals SHARED = new Totals();
    private final long capture = System.nanoTime();
    private final Map<Long, Totals> owners = new HashMap<>();
    private final Map<String, Totals> rows = new HashMap<>();
    private Instant begin, end;
    private long other;
    private int collections;
    private long first, last, low = Long.MAX_VALUE;
    private boolean partial;
    private Throwable failure;

    @Name(MARKER)
    @Enabled(false)
    @StackTrace(false)
    static final class Marker extends Event {
        long capture;
        Class<?> main;
        String plugin;
        boolean finish;
    }

    static MemoryReport run(Map<String, Class<?>> plugins, int seconds, Path folder, CountDownLatch stop)
            throws IOException, InterruptedException {
        if (Thread.interrupted()) throw new InterruptedException();
        var sample = new MemoryCapture();
        plugins.keySet().forEach(name -> sample.rows.put(name, new Totals()));
        Path file = null;
        try {
            Instant started;
            try (var recording = new Recording()) {
                recording.setMaxSize(32L << 20);
                recording.enable(Marker.class);
                recording.enable("jdk.GCHeapSummary");
                recording.enable("jdk.DataLoss");
                recording.enable("jdk.ClassLoaderStatistics").with("period", "endChunk");
                recording.enable("jdk.ObjectAllocationSample").withStackTrace().with("throttle", "100/s");
                recording.enable("jdk.OldObjectSample").withStackTrace().with("cutoff", "0 ns");
                recording.start();
                started = recording.getStartTime();
                plugins.forEach((name, main) -> sample.mark(name, main, false));
                sample.mark(null, null, false);
                stop.await(seconds, TimeUnit.SECONDS);
                sample.mark(null, null, true);
                // A busy JVM can rotate out the first chunk. Leave a second map for that case.
                plugins.forEach((name, main) -> sample.mark(name, main, false));
                recording.stop();
                if (Thread.interrupted()) throw new InterruptedException();
                Files.createDirectories(folder);
                file = Files.createTempFile(folder, "memory-", ".jfr");
                recording.dump(file);
            }
            sample.read(file);
            if (sample.begin == null && sample.end != null) {
                // Without the opening marker the first pass only collected the surviving map.
                sample.partial = true;
                sample.begin = started;
                sample.end = null;
                sample.read(file);
            }
            return sample.report();
        } finally {
            if (file != null) Files.deleteIfExists(file);
        }
    }

    private void read(Path file) throws IOException, InterruptedException {
        if (Thread.interrupted()) throw new InterruptedException();
        try (var stream = EventStream.openFile(file)) {
            // Bind loaders before consuming allocations. No event or frame escapes its callback.
            stream.setOrdered(true);
            stream.setReuse(true);
            stream.onEvent(MARKER, this::marker);
            stream.onEvent("jdk.DataLoss", event -> partial = true);
            stream.onEvent("jdk.ClassLoaderStatistics", this::metadata);
            stream.onEvent("jdk.GCHeapSummary", this::heap);
            stream.onEvent("jdk.ObjectAllocationSample", this::allocation);
            stream.onEvent("jdk.OldObjectSample", this::oldObject);
            stream.onError(error -> {
                failure = error;
                stream.close();
            });
            stream.onFlush(() -> {
                if (Thread.currentThread().isInterrupted()) stream.close();
            });
            stream.start();
        }
        if (Thread.interrupted()) throw new InterruptedException();
        if (failure != null) throw new IOException("JFR reader failed", failure);
    }

    private void mark(String plugin, Class<?> main, boolean finish) {
        Marker event = new Marker();
        event.capture = capture;
        event.main = main;
        event.plugin = plugin;
        event.finish = finish;
        event.commit();
    }

    private void marker(RecordedEvent event) {
        if (event.getLong("capture") != capture) return;
        String name = event.getString("plugin");
        if (name == null) {
            if (event.getBoolean("finish")) end = event.getStartTime();
            else begin = event.getStartTime();
            return;
        }
        if (begin != null) return;
        var main = event.getClass("main");
        if (main == null || main.getClassLoader() == null || !rows.containsKey(name)) {
            partial = true;
            return;
        }
        var mapped = owners.merge(main.getClassLoader().getId(), rows.get(name), (a, b) -> a == b ? a : SHARED);
        if (mapped == SHARED) partial = true;
    }

    private void metadata(RecordedEvent event) {
        // End-of-chunk metadata and old-object samples can arrive after the closing marker.
        RecordedClassLoader loader = event.getValue("classLoader");
        if (loader == null || begin == null) return;
        Totals row = owners.get(loader.getId());
        if (row != null && row != SHARED) {
            row.metadata = event.getLong("blockSize") + event.getLong("hiddenBlockSize");
        }
    }

    private void heap(RecordedEvent event) {
        if (begin == null || end != null || !"After GC".equals(event.getString("when"))) return;
        last = event.getLong("heapUsed");
        if (collections++ == 0) first = last;
        low = Math.min(low, last);
    }

    private void allocation(RecordedEvent event) {
        if (begin == null || end != null) return;
        long weight = event.getLong("weight");
        Totals row = origin(event, 0);
        if (row == null) other += weight;
        else {
            row.bytes += weight;
            row.samples++;
        }
    }

    private void oldObject(RecordedEvent event) {
        if (begin == null) return;
        long age = event.getDuration("objectAge").toSeconds();
        if (age < 5) return;
        Instant allocated = event.getInstant("allocationTime");
        if (allocated.isBefore(begin) || (end != null && allocated.isAfter(end))) return;
        Totals row = origin(event, age);
        if (row != null) row.old++;
    }

    private Totals origin(RecordedEvent event, long age) {
        var trace = event.getStackTrace();
        if (trace == null) return null;
        for (var frame : trace.getFrames()) {
            var method = frame.getMethod();
            if (method == null) continue;
            var loader = method.getType().getClassLoader();
            if (loader == null) continue;
            Totals row = owners.get(loader.getId());
            if (row == null) continue;
            // An ambiguous inner frame must not be charged to a different plugin further down.
            if (row == SHARED) return null;
            if (age > row.oldest) {
                row.oldest = age;
                row.oldestBytes = event.getLong("objectSize");
                row.site = method.getType().getName() + "." + method.getName();
            }
            return row;
        }
        return null;
    }

    private MemoryReport report() throws IOException {
        if (begin == null || end == null || end.isBefore(begin)) throw new IOException("Missing JFR sample boundaries");
        double seconds = Math.max(.001, Duration.between(begin, end).toNanos() / 1e9);
        return new MemoryReport(end, seconds, rows.entrySet().stream().map(e -> e.getValue().row(e.getKey())).toList(),
                other, collections, first, last, low, partial || owners.size() != rows.size());
    }

    private static final class Totals {
        long metadata = -1, bytes, oldest, oldestBytes;
        int samples, old;
        String site = "";

        MemoryReport.Row row(String name) {
            return new MemoryReport.Row(name, metadata, bytes, samples, old, oldest, oldestBytes, site);
        }
    }
}
