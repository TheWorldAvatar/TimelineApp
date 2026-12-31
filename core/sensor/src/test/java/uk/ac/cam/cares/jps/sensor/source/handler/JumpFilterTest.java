package uk.ac.cam.cares.jps.sensor.source.handler;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class JumpFilterTest {
    private static final double LAT = 1.3000, LON = 103.8000;

    /** Latitude the given number of metres north of LAT. */
    private static double north(double metres) {
        return LAT + metres / 111_195.0;
    }

    private static boolean at(JumpFilter f, double metres, long seconds, float speed, boolean weak) {
        return f.accept(north(metres), LON, 50f, seconds * 1000, speed, weak);
    }

    @Test
    public void isolatedSpikeIsHeld() {
        JumpFilter f = new JumpFilter();
        assertTrue(at(f, 0, 0, 1f, false));
        assertFalse(at(f, 1546, 2, -1f, true));
        assertTrue(at(f, 100, 4, 0f, true));
    }

    @Test
    public void spikeAfterLongStayIsHeldOnWeakSignal() {
        JumpFilter f = new JumpFilter();
        at(f, 0, 0, 0f, false);
        f.stillThere(600_000);
        assertFalse(at(f, 1546, 720, -1f, true));
    }

    @Test
    public void lastingMoveIsAcceptedAfterConfirmation() {
        JumpFilter f = new JumpFilter();
        at(f, 0, 0, 0f, true);
        for (int s = 2; s < 22; s += 2) {
            assertFalse(at(f, 2000, s, -1f, true));
        }
        assertTrue(at(f, 2000, 22, -1f, true));
    }

    @Test
    public void drivingIsNotDelayed() {
        JumpFilter f = new JumpFilter();
        for (int s = 0; s <= 120; s += 2) {
            assertTrue(at(f, 25 * s, s, 25f, false));
        }
    }

    @Test
    public void reportedSpeedBacksAMoveOnWeakSignal() {
        JumpFilter f = new JumpFilter();
        at(f, 0, 0, 20f, true);
        assertTrue(at(f, 1200, 60, 20f, true));
    }

    @Test
    public void scatteredStraysAreNeverConfirmed() {
        JumpFilter f = new JumpFilter();
        at(f, 0, 0, 0f, true);
        for (int s = 2; s <= 60; s += 2) {
            assertFalse(at(f, s % 4 == 0 ? 3000 : -3000, s, -1f, true));
        }
    }
}
