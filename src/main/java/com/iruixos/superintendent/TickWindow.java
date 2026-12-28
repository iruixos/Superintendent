package com.iruixos.superintendent;

import java.util.Arrays;

final class TickWindow {
    static final int CAPACITY = 200;
    private static final int RECOVERY_TICKS = 20;
    private static final double PRESSURE_MS = 45;
    private static final double RECOVERY_MS = 40;

    private final double[] durations = new double[CAPACITY];
    private int next;
    private int count;
    private int healthyTicks;
    private boolean ready;

    void record(double milliseconds) {
        if (!Double.isFinite(milliseconds) || milliseconds < 0) {
            healthyTicks = 0;
            ready = false;
            return;
        }
        durations[next] = milliseconds;
        next = (next + 1) % durations.length;
        count = Math.min(count + 1, durations.length);

        if (milliseconds >= PRESSURE_MS) ready = false;
        if (!ready) {
            healthyTicks = milliseconds <= RECOVERY_MS ? healthyTicks + 1 : 0;
            ready = healthyTicks >= RECOVERY_TICKS;
        }
    }

    boolean ready() {
        return ready;
    }

    // Sorting is only needed when an operator explicitly requests status.
    Summary summarize() {
        if (count == 0) return new Summary(0, 0, 0, 0);
        double[] sorted = Arrays.copyOf(durations, count);
        Arrays.sort(sorted);
        int overBudget = 0;
        for (double duration : sorted) {
            if (duration > 50) overBudget++;
        }
        int p99Index = (int) Math.ceil(0.99 * count) - 1;
        return new Summary(count, sorted[p99Index], sorted[count - 1], overBudget);
    }

    record Summary(int count, double p99, double peak, int overBudget) {}
}
