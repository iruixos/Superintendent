package com.iruixos.superintendent;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

record MemoryReport(Instant end, double seconds, List<Row> rows, long other, int collections,
                    long first, long last, long low, boolean incomplete) {
    record Row(String name, long metadata, long bytes, int samples, int old, long oldest, long oldestBytes, String site) {}
    private static final int PAGE = 7;
    private static final String PARTIAL = "Partial recording. Some data may be missing or shared between plugins.";

    MemoryReport {
        rows = rows.stream().sorted(Comparator.comparingLong(Row::bytes).reversed()
                .thenComparing(Row::name, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    List<String> names() {
        return rows.stream().map(Row::name).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private String duration() {
        return seconds < 1 ? "<1s" : Math.round(seconds) + "s";
    }

    static String size(long bytes) {
        if (bytes < 0) return "n/a";
        return bytes < 1048576 ? String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0)
                : String.format(Locale.ROOT, "%.2f MiB", bytes / 1048576.0);
    }

    String trend(int players) {
        return end.truncatedTo(ChronoUnit.SECONDS) + " | " + duration() + " | " + players
                + " online at start | " + collections + " collections | post-GC low "
                + (collections == 0 ? "n/a" : size(low)) + (incomplete ? " (partial)" : "");
    }

    List<String> detail(String name) {
        for (Row row : rows) {
            if (!row.name.equalsIgnoreCase(name)) continue;
            var lines = new ArrayList<String>();
            lines.add(row.name + " | " + end.truncatedTo(ChronoUnit.SECONDS) + " | metadata " + size(row.metadata));
            if (incomplete) lines.add(PARTIAL);
            lines.add(row.samples == 0 ? "No allocation samples."
                    : "Estimated " + size(row.bytes) + " allocated over " + duration()
                    + " from " + row.samples + " samples.");
            if (row.old > 0) {
                lines.add("Oldest of " + row.old + " old samples: " + row.oldest + "s, "
                        + row.oldestBytes + " bytes (object alone).");
                lines.add("Nearest plugin frame at allocation: " + row.site);
                lines.add("The allocation site may differ from the code retaining this object.");
            } else lines.add("No old samples observed. Sampling can miss retained objects.");
            return lines;
        }
        return List.of("Plugin absent from this sample. Check the name in /superintendent memory.");
    }

    List<String> lines(int page) {
        int pages = Math.max(1, Math.ceilDiv(rows.size(), PAGE));
        if (page < 1 || page > pages) return List.of("Choose a memory page from 1 to " + pages + ".");
        List<String> result = new ArrayList<>();
        result.add("Last sample " + end.truncatedTo(ChronoUnit.SECONDS) + " (" + duration()
                + ") | page " + page + "/" + pages);
        if (incomplete) result.add(PARTIAL);
        result.add(collections < 2 ? "Too few collections for a post-GC trend. Try a longer sample."
                : "Heap after GC (first → last of " + collections + "): " + size(first) + " → " + size(last));
        result.add("Plugin | class metadata | estimated allocations/s (samples) | old samples ≥5s");
        int from = (page - 1) * PAGE;
        for (Row r : rows.subList(from, Math.min(rows.size(), from + PAGE))) {
            result.add(r.name + " | " + size(r.metadata) + " | "
                    + (r.samples == 0 ? "unsampled" : size(Math.round(r.bytes / seconds)) + "/s (" + r.samples + ")")
                    + " | " + r.old + (r.old > 0 ? " (oldest " + r.oldest + "s)" : ""));
        }
        result.add("Server / unattributed allocations: " + (other == 0 ? "unsampled" : size(Math.round(other / seconds)) + "/s"));
        result.add("Allocation rate is not retained RAM. Compare repeated post-GC levels at similar load.");
        result.add("Inspect an allocation site: /superintendent memory show <plugin>");
        if (page < pages) result.add("Next: /superintendent memory " + (page + 1));
        return result;
    }
}
