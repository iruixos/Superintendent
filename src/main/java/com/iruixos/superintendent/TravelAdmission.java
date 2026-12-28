package com.iruixos.superintendent;

import com.iruixos.superintendent.api.SuperintendentService.Permit;
import java.util.Optional;

final class TravelAdmission {
    private final int limit;
    private int active;
    private long granted;
    private long declined;

    TravelAdmission(int limit) {
        if (limit < 1 || limit > 8) throw new IllegalArgumentException("Expected 1–8 preparation slots");
        this.limit = limit;
    }

    synchronized Optional<Permit> acquire(boolean accepting) {
        if (!accepting || active >= limit) {
            declined++;
            return Optional.empty();
        }
        active++;
        granted++;
        return Optional.of(new Lease());
    }

    synchronized Stats stats() {
        return new Stats(active, limit, granted, declined);
    }

    record Stats(int active, int limit, long granted, long declined) {}

    private final class Lease implements Permit {
        private boolean closed;

        @Override
        public void close() {
            synchronized (TravelAdmission.this) {
                if (!closed) {
                    closed = true;
                    active--;
                }
            }
        }
    }
}
