package com.rishi.cobbie.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UseSessionTest {

    @Test
    void chargeAdvancesAcrossTicksAndReportsRemainingTime() {
        UseSession session = new UseSession();
        session.start(72000, 20);

        UseSession.Tick first = session.tick();
        assertEquals(1, first.elapsedTicks());
        assertEquals(71999, first.remainingTicks());
        assertFalse(first.release());

        for (int i = 1; i < 20; i++) session.tick();
        UseSession.Tick release = session.tick();

        assertEquals(20, release.elapsedTicks());
        assertEquals(71980, release.remainingTicks());
        assertTrue(release.release());
        assertEquals(UseSession.Status.READY, session.status());
    }

    @Test
    void releaseCanHappenOnlyOnce() {
        UseSession session = new UseSession();
        session.start(100, 5);
        for (int i = 0; i < 5; i++) session.tick();

        session.release();
        assertEquals(UseSession.Status.RELEASED, session.status());
        assertThrows(IllegalStateException.class, session::release);
        assertFalse(session.tick().release());
    }

    @Test
    void cancellationClearsElapsedTimeAndCannotRelease() {
        UseSession session = new UseSession();
        session.start(100, 10);
        session.tick();
        session.tick();

        session.cancel();

        assertEquals(UseSession.Status.CANCELLED, session.status());
        assertEquals(0, session.elapsedTicks());
        assertThrows(IllegalStateException.class, session::release);
    }

    @Test
    void invalidDurationsAndChargeTargetsAreRejected() {
        UseSession session = new UseSession();
        assertThrows(IllegalArgumentException.class, () -> session.start(0, 1));
        assertThrows(IllegalArgumentException.class, () -> session.start(10, 0));
        assertThrows(IllegalArgumentException.class, () -> session.start(10, 11));
    }
}
