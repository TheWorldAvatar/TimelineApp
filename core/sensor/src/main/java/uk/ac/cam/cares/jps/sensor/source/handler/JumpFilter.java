package uk.ac.cam.cares.jps.sensor.source.handler;

/**
 * Holds back a fix that jumps away from the last confirmed position until later fixes agree with it.
 *
 * Poor signal can produce a single fix far from the user which still reports a good accuracy, so
 * accuracy alone does not catch it. A real move keeps being reported at the new place; a stray fix
 * does not. Plain Java (no Android classes) so it can be unit tested. Not thread safe: the caller
 * synchronises. Times are on the monotonic clock of the fix.
 */
final class JumpFilter {

    static final double MIN_JUMP_M = 200;          // smaller moves are never questioned
    static final double MAX_PLAUSIBLE_MPS = 70;    // ~250 km/h
    static final float MOVING_MPS = 3f;            // reported speed that backs up a move on weak signal
    static final int CONFIRM_FIXES = 3;
    static final long CONFIRM_SPAN_MS = 20_000;
    static final long CANDIDATE_GAP_MS = 30_000;   // a longer silence restarts confirmation

    private static final class Point {
        final double lat, lon;
        final float accuracy;
        final long timeMs;

        Point(double lat, double lon, float accuracy, long timeMs) {
            this.lat = lat;
            this.lon = lon;
            this.accuracy = accuracy;
            this.timeMs = timeMs;
        }
    }

    private Point anchor;       // last confirmed position
    private Point candidate;    // latest fix of an unconfirmed jump
    private long candidateSinceMs;
    private int candidateCount;

    void reset() {
        anchor = null;
        candidate = null;
    }

    /** The user is known to still be at the anchor (e.g. a stationary fix), so refresh its time. */
    void stillThere(long timeMs) {
        if (anchor != null && timeMs > anchor.timeMs) {
            anchor = new Point(anchor.lat, anchor.lon, anchor.accuracy, timeMs);
            candidate = null;
        }
    }

    /**
     * @param speed      reported speed in m/s, or a negative value if the fix has none
     * @param weakSignal true if too few satellites are in use
     * @return true if the fix should be used; it then becomes the new anchor
     */
    boolean accept(double lat, double lon, float accuracy, long timeMs, float speed, boolean weakSignal) {
        Point fix = new Point(lat, lon, accuracy, timeMs);
        if (anchor == null) {
            anchor = fix;
            return true;
        }
        if (timeMs <= anchor.timeMs) {
            return false;   // old or repeated measurement
        }

        double moved = movedMetres(anchor, fix);
        boolean tooFast = moved > MAX_PLAUSIBLE_MPS * (timeMs - anchor.timeMs) / 1000.0;
        boolean unbacked = weakSignal && speed < MOVING_MPS;
        if (moved <= MIN_JUMP_M || !(tooFast || unbacked)) {
            anchor = fix;
            candidate = null;
            return true;
        }

        boolean agrees = candidate != null
                && timeMs > candidate.timeMs
                && timeMs - candidate.timeMs <= CANDIDATE_GAP_MS
                && movedMetres(candidate, fix)
                        <= Math.max(MIN_JUMP_M, MAX_PLAUSIBLE_MPS * (timeMs - candidate.timeMs) / 1000.0);
        if (!agrees) {
            candidateSinceMs = timeMs;
            candidateCount = 0;
        }
        candidate = fix;
        candidateCount++;

        if (candidateCount >= CONFIRM_FIXES && timeMs - candidateSinceMs >= CONFIRM_SPAN_MS) {
            anchor = fix;
            candidate = null;
            return true;
        }
        return false;
    }

    /** Distance between two points, less what their accuracy radii could explain (haversine). */
    private static double movedMetres(Point a, Point b) {
        double dLat = Math.toRadians(b.lat - a.lat);
        double dLon = Math.toRadians(b.lon - a.lon);
        double h = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(a.lat)) * Math.cos(Math.toRadians(b.lat))
                * Math.pow(Math.sin(dLon / 2), 2);
        double distance = 2 * 6_371_000 * Math.asin(Math.sqrt(h));
        return Math.max(0, distance - a.accuracy - b.accuracy);
    }
}
