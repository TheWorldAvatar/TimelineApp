package uk.ac.cam.cares.jps.sensor.source.activity;

import android.location.Location;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import org.apache.log4j.Logger;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import uk.ac.cam.cares.jps.sensor.source.database.SensorLocalSource;
import uk.ac.cam.cares.jps.sensor.source.handler.LocationHandler;

/**
 * Classifies the user's activity from location speed only, the same way for real and mock fixes.
 */
public class SensorActivityClassifier {

    private static final double STILL_MAX_MPS = 0.5;     // below = still
    private static final double WALK_MAX_MPS = 2.8;      // ~10 km/h, below = walking
    private static final double BIKE_MAX_MPS = 7.0;      // ~25 km/h, below = bike, above = vehicle

    private static final long SAMPLE_INTERVAL_MS = 5_000;
    private static final int SMOOTHING_SAMPLES = 3;      // median of these, to drop single spikes
    private static final long MAX_FIX_AGE_MS = 10_000;
    private static final long MAX_DERIVE_GAP_MS = 15_000;
    private static final float MAX_ACCURACY_M = 25f;
    private static final int CONFIDENCE = 90;

    private final Logger LOGGER = Logger.getLogger(SensorActivityClassifier.class);
    private final SensorLocalSource sensorLocalSource;
    private final LocationHandler locationHandler; // may be null when location is not recorded
    private final String sessionId;
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor();

    private HandlerThread handlerThread;
    private Handler handler;
    private volatile boolean stopped = false;

    // only touched on the handler thread
    private final Deque<Float> speeds = new ArrayDeque<>();
    private LocationHandler.ReceivedFix previousFix;

    public SensorActivityClassifier(SensorLocalSource sensorLocalSource,
                                    LocationHandler locationHandler,
                                    String sessionId) {
        this.sensorLocalSource = sensorLocalSource;
        this.locationHandler = locationHandler;
        this.sessionId = sessionId;
    }

    public synchronized void start() {
        if (handlerThread != null) {
            return;
        }
        if (locationHandler == null) {
            LOGGER.warn("ACTIVITY: location is not recorded, so there is no speed to classify");
            return;
        }
        stopped = false;
        handlerThread = new HandlerThread("ActivityClassifier");
        handlerThread.start();
        handler = new Handler(handlerThread.getLooper());
        handler.postDelayed(sampler, SAMPLE_INTERVAL_MS);
        LOGGER.info("ACTIVITY classifier started (speed only, session=" + sessionId + ")");
    }

    public synchronized void stop() {
        stopped = true;
        if (handlerThread == null) {
            return;
        }
        handler.removeCallbacks(sampler);
        handlerThread.quitSafely();
        handlerThread = null;
        dbExecutor.shutdown();
        LOGGER.info("ACTIVITY classifier stopped");
    }

    private final Runnable sampler = new Runnable() {
        @Override
        public void run() {
            if (stopped) {
                return;
            }
            sample();
            handler.postDelayed(this, SAMPLE_INTERVAL_MS);
        }
    };

    private void sample() {
        LocationHandler.ReceivedFix fix =
                locationHandler.getLatestReceivedFix(MAX_FIX_AGE_MS, MAX_ACCURACY_M);
        Float speed = fix == null ? null : speedOf(fix);
        if (fix != null) {
            previousFix = fix;
        }
        if (speed == null) {
            speeds.clear();   // don't smooth across a gap
            LOGGER.info("ACTIVITY speed=n/a -> lost_signal");
            publish("lost_signal");
            return;
        }
        speeds.addLast(speed);
        if (speeds.size() > SMOOTHING_SAMPLES) {
            speeds.removeFirst();
        }
        float median = median();
        String label = labelFor(median);
        LOGGER.info(String.format("ACTIVITY speed=%.2f median=%.2f -> %s", speed, median, label));
        publish(label);
    }

    /**
     * The provider's speed. Some fixes, mock ones especially, have none (or always 0), so it is
     * then worked out from the distance covered since the previous fix.
     */
    private Float speedOf(LocationHandler.ReceivedFix fix) {
        Location location = fix.location;
        boolean reported = location.hasSpeed()
                && !(locationHandler.isUseMockLocation() && location.getSpeed() == 0f);
        if (reported) {
            return location.getSpeed();
        }
        long gapMs = previousFix == null ? 0 : fix.receivedMs - previousFix.receivedMs;
        if (gapMs <= 0 || gapMs > MAX_DERIVE_GAP_MS) {
            return location.hasSpeed() ? location.getSpeed() : null;
        }
        float distance = previousFix.location.distanceTo(location);
        // movement smaller than the accuracy radius is GPS jitter
        if (location.hasAccuracy() && distance < location.getAccuracy()
                && !locationHandler.isUseMockLocation()) {
            return 0f;
        }
        return distance / (gapMs / 1000f);
    }

    private float median() {
        float[] sorted = new float[speeds.size()];
        int i = 0;
        for (float s : speeds) {
            sorted[i++] = s;
        }
        Arrays.sort(sorted);
        int mid = sorted.length / 2;
        return sorted.length % 2 == 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2f;
    }

    private static String labelFor(float speed) {
        if (speed < STILL_MAX_MPS) return "still";
        if (speed < WALK_MAX_MPS) return "walking";
        if (speed < BIKE_MAX_MPS) return "bike";
        return "vehicle";
    }

    private void publish(String label) {
        long timestampMs = System.currentTimeMillis();
        synchronized (this) {
            if (!stopped && !dbExecutor.isShutdown()) {
                dbExecutor.execute(() ->
                        sensorLocalSource.saveActivityData(label, CONFIDENCE, timestampMs, sessionId));
            }
        }
    }
}
