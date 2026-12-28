package com.iruixos.superintendent;

import com.iruixos.superintendent.api.SuperintendentService.Permit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TravelAdmissionTest {
    @Test void rejectsLimitsOutsideTheConfiguredRange() {
        assertThrows(IllegalArgumentException.class, () -> new TravelAdmission(0));
        assertThrows(IllegalArgumentException.class, () -> new TravelAdmission(9));
        assertEquals(8, new TravelAdmission(8).stats().limit());
    }

    @Test void fallbackAndReleasesNeverStealSlotsFromAnActiveTrip() {
        TravelAdmission admission = new TravelAdmission(2);
        assertTrue(admission.acquire(false).isEmpty());
        Permit first = admission.acquire(true).orElseThrow();
        Permit second = admission.acquire(true).orElseThrow();
        assertTrue(admission.acquire(true).isEmpty());
        first.close();
        Permit third = admission.acquire(true).orElseThrow();
        first.close();
        assertTrue(admission.acquire(true).isEmpty());
        assertEquals(new TravelAdmission.Stats(2, 2, 3, 3), admission.stats());
        second.close();
        third.close();
        assertEquals(0, admission.stats().active());
    }

    @Test void completionCanReleaseFromOtherThreadsExactlyOnce() throws InterruptedException {
        TravelAdmission admission = new TravelAdmission(1);
        Permit lease = admission.acquire(true).orElseThrow();
        Thread first = Thread.ofPlatform().start(lease::close);
        Thread second = Thread.ofPlatform().start(lease::close);
        first.join();
        second.join();
        assertEquals(0, admission.stats().active());
        assertTrue(admission.acquire(true).isPresent());
        assertTrue(admission.acquire(true).isEmpty());
    }
}
