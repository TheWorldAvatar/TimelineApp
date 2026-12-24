package uk.ac.cam.cares.jps.sensor.source.activity;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import androidx.core.content.ContextCompat;

import org.apache.log4j.Logger;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import uk.ac.cam.cares.jps.sensor.source.database.SensorLocalSource;
import uk.ac.cam.cares.jps.sensor.source.handler.LocationHandler;

/**
 * Classifies the user's activity from the phone's own sensors, with NO Google Play services.
 */
public class SensorActivityClassifier implements SensorEventListener {

    // ---- timing -----------------------------------------------------------------------------
    private static final double SPEED_ONLY_STILL_MAX = 0.3;   // m/s (~1 km/h), below = still
    private static final double SPEED_ONLY_WALK_MAX = 2.8;    // m/s (~10 km/h), below = walking
    private static final double SPEED_ONLY_BIKE_MAX = 7.0;    // m/s (~25 km/h), below = bike, above = vehicle

    private static final long WINDOW_MS = 5_000;
    private static final int SMOOTHING_WINDOWS = 3;
    private static final long MAX_SPEED_AGE_MS = 10_000;
    private static final int MIN_SAMPLES_PER_WINDOW = 50;   // ~1/5 of the expected 50 Hz * 5 s
    private static final int EXPECTED_SAMPLES_PER_WINDOW = 250;

    // ---- thresholds -------------------------------------------------------------------------
    private static final double STILL_SIGMA = 0.12;          // m/s^2, below = phone not moving
    private static final double BUMPY_SIGMA = 0.60;          // m/s^2, pedalling / rough surface
    private static final double STEP_CADENCE_MIN = 0.8;      // steps/s, below = no stepping
    private static final double RUNNING_CADENCE_MIN = 2.2;   // steps/s
    private static final double SPEED_STILL = 0.5;           // m/s
    private static final double SPEED_WALK_MAX = 2.8;        // m/s
    private static final double SPEED_RUN_MAX = 5.5;         // m/s
    private static final double SPEED_BIKE_MAX = 7.0;        // m/s
    private static final double SPEED_VEHICLE = 8.0;         // m/s

    // ---- movement over time ------------------------------------------------------------------
    private static final long MOVEMENT_WINDOW_MS = 2 * 60 * 1000;
    private static final float MOVEMENT_MIN_M = 30f;         // net distance within the window
    private static final float MOVEMENT_MAX_ACCURACY_M = 25f;

    // ---- peak counting fallback (when no step detector) --------------------------------------
    private static final double PEAK_THRESHOLD = 0.8;        // m/s^2 above the running mean
    private static final long MIN_PEAK_GAP_MS = 300;

    /** Results below this confidence are not stored. */
    public static final int MIN_CONFIDENCE_TO_RECORD = 50;

    private final Logger LOGGER = Logger.getLogger(SensorActivityClassifier.class);
    private final Context context;
    private final SensorManager sensorManager;
    private final SensorLocalSource sensorLocalSource;
    private final LocationHandler locationHandler; // may be null when location is not recorded
    private final String sessionId;
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor();

    private HandlerThread handlerThread;
    private boolean running = false;
    private boolean useStepDetector = false;

    // window accumulators (only touched on the handler thread)
    private long windowStartMs;
    private int sampleCount;
    private double mean;
    private double m2;
    private int detectorSteps;
    private int peakSteps;
    private double runningMean = 9.81;
    private boolean aboveThreshold = false;
    private long lastPeakMs = 0;

    private volatile boolean stopped = false;

    private final Deque<Result> recent = new ArrayDeque<>();
    private final Deque<TrackPoint> track = new ArrayDeque<>();

    private static class TrackPoint {
        final long timeMs;
        final Location location;

        TrackPoint(long timeMs, Location location) {
            this.timeMs = timeMs;
            this.location = location;
        }
    }

    private static class Result {
        final String label;
        final int confidence;

        Result(String label, int confidence) {
            this.label = label;
            this.confidence = confidence;
        }
    }

    public SensorActivityClassifier(Context context,
                                    SensorManager sensorManager,
                                    SensorLocalSource sensorLocalSource,
                                    LocationHandler locationHandler) {
        this(context, sensorManager, sensorLocalSource, locationHandler, null);
    }

    public SensorActivityClassifier(Context context,
                                    SensorManager sensorManager,
                                    SensorLocalSource sensorLocalSource,
                                    LocationHandler locationHandler,
                                    String sessionId) {
        this.context = context;
        this.sensorManager = sensorManager;
        this.sensorLocalSource = sensorLocalSource;
        this.locationHandler = locationHandler;
        this.sessionId = sessionId;
    }

    public synchronized void start() {
        stopped = false;
        if (running) {
            return;
        }
        Sensor accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accelerometer == null) {
            LOGGER.error("ACTIVITY: no accelerometer on this device, cannot classify activity");
            return;
        }
        handlerThread = new HandlerThread("ActivityClassifier");
        handlerThread.start();
        Handler handler = new Handler(handlerThread.getLooper());

        resetWindow(System.currentTimeMillis());
        recent.clear();
        track.clear();

        // ~50 Hz is needed to see walking cadence (SENSOR_DELAY_NORMAL is ~5 Hz)
        sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME, handler);

        Sensor stepDetector = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
        boolean permitted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION)
                == PackageManager.PERMISSION_GRANTED;
        useStepDetector = stepDetector != null && permitted
                && sensorManager.registerListener(this, stepDetector, SensorManager.SENSOR_DELAY_NORMAL, handler);

        LOGGER.info("ACTIVITY classifier started (session=" + sessionId
                + ", stepDetector=" + useStepDetector
                + ", speedSource=" + (locationHandler != null ? "location" : "none") + ")");
        running = true;
    }

    public synchronized void stop() {
        stopped = true;
        if (!running) {
            return;
        }
        sensorManager.unregisterListener(this);
        if (handlerThread != null) {
            handlerThread.quitSafely();
            handlerThread = null;
        }
        running = false;
        dbExecutor.shutdown();
        LOGGER.info("ACTIVITY classifier stopped");
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        long now = System.currentTimeMillis();

        if (event.sensor.getType() == Sensor.TYPE_STEP_DETECTOR) {
            detectorSteps++;
            return;
        }
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) {
            return;
        }

        double x = event.values[0];
        double y = event.values[1];
        double z = event.values[2];
        double magnitude = Math.sqrt(x * x + y * y + z * z);

        // Welford running variance of the magnitude
        sampleCount++;
        double delta = magnitude - mean;
        mean += delta / sampleCount;
        m2 += delta * (magnitude - mean);

        // peak counting fallback for cadence
        runningMean += 0.02 * (magnitude - runningMean);
        double deviation = magnitude - runningMean;
        if (deviation > PEAK_THRESHOLD) {
            if (!aboveThreshold && now - lastPeakMs >= MIN_PEAK_GAP_MS) {
                peakSteps++;
                lastPeakMs = now;
            }
            aboveThreshold = true;
        } else {
            aboveThreshold = false;
        }

        if (now - windowStartMs >= WINDOW_MS) {
            finishWindow(now);
            resetWindow(now);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // not needed
    }

    private void resetWindow(long now) {
        windowStartMs = now;
        sampleCount = 0;
        mean = 0;
        m2 = 0;
        detectorSteps = 0;
        peakSteps = 0;
    }

    private void finishWindow(long now) {
        // Mock location apps move the position without moving the phone, so only speed is meaningful
        // then. With real data, use the accelerometer and steps as well.
        if (locationHandler != null && locationHandler.isUseMockLocation()) {
            recent.clear();   // don't smooth across a mode change
            finishWindowSpeedOnly(now);
            return;
        }
        if (sampleCount < MIN_SAMPLES_PER_WINDOW) {
            LOGGER.info("ACTIVITY window skipped: only " + sampleCount + " accelerometer samples");
            return;
        }
        double windowSec = (now - windowStartMs) / 1000.0;
        double sigma = Math.sqrt(m2 / sampleCount);
        int steps = useStepDetector ? detectorSteps : peakSteps;
        double cadence = steps / windowSec;
        Float speed = locationHandler != null ? locationHandler.getRecentSpeedMps(MAX_SPEED_AGE_MS) : null;
        double coverage = Math.min(1.0, sampleCount / (double) EXPECTED_SAMPLES_PER_WINDOW);

        Result result = classify(sigma, cadence, speed);
        int adjusted = (int) Math.round(result.confidence * (0.8 + 0.2 * coverage));
        result = new Result(result.label, adjusted);

        // low speed and few steps can still be a slow walk
        if (hasMoved() && ("still".equals(result.label) || "lost_signal".equals(result.label))) {
            result = new Result("walking", 60);
        }

        LOGGER.info(String.format("ACTIVITY window: sigma=%.3f cadence=%.2f/s speed=%s -> %s (%d)",
                sigma, cadence, speed == null ? "n/a" : String.format("%.2f", speed),
                result.label, result.confidence));

        recent.addLast(result);
        while (recent.size() > SMOOTHING_WINDOWS) {
            recent.removeFirst();
        }
        publish(smooth(), now);
    }

    private void finishWindowSpeedOnly(long now) {
        Float speed = locationHandler != null ? locationHandler.getRecentSpeedMps(MAX_SPEED_AGE_MS) : null;
        String label;
        if (speed == null || speed < SPEED_ONLY_STILL_MAX) {
            label = "still";
        } else if (speed < SPEED_ONLY_WALK_MAX) {
            label = "walking";
        } else if (speed < SPEED_ONLY_BIKE_MAX) {
            label = "bike";
        } else {
            label = "vehicle";
        }
        if (hasMoved() && "still".equals(label)) {
            label = "walking";
        }
        LOGGER.info("ACTIVITY (speed-only) speed=" + (speed == null ? "n/a" : String.format("%.2f", speed))
                + " -> " + label);
        publish(new Result(label, 90), now);
    }

    /**
     * Samples the position and reports whether it is now well away from where it was up to
     * {@link #MOVEMENT_WINDOW_MS} ago. Call once per window so the track stays filled.
     */
    private boolean hasMoved() {
        long now = SystemClock.elapsedRealtime();
        Location fix = locationHandler != null
                ? locationHandler.getLatestFix(MAX_SPEED_AGE_MS, MOVEMENT_MAX_ACCURACY_M) : null;
        if (fix != null) {
            track.addLast(new TrackPoint(now, fix));
        }
        while (!track.isEmpty() && now - track.peekFirst().timeMs > MOVEMENT_WINDOW_MS) {
            track.removeFirst();
        }
        if (track.size() < 2) {
            return false;
        }
        Location first = track.peekFirst().location;
        Location last = track.peekLast().location;
        float accuracy = last.hasAccuracy() ? last.getAccuracy() : 0f;
        return first.distanceTo(last) >= Math.max(MOVEMENT_MIN_M, accuracy);
    }

    private Result classify(double sigma, double cadence, Float speed) {
        boolean stepping = cadence >= STEP_CADENCE_MIN;
        boolean running = cadence >= RUNNING_CADENCE_MIN;

        if (speed != null) {
            double v = speed;
            if (v < SPEED_STILL) {
                if (sigma < STILL_SIGMA && !stepping) return new Result("still", 90);
                if (stepping) return new Result("walking", 60);
                return new Result("still", 70);
            }
            if (v < SPEED_WALK_MAX) {
                if (stepping) return new Result("walking", 90);
                if (sigma >= BUMPY_SIGMA) return new Result("bike", 50);
                return new Result("walking", 60);
            }
            if (v < SPEED_RUN_MAX && stepping && running) {
                return new Result("walking", 65);
            }
            if (v >= SPEED_VEHICLE) {
                return new Result("vehicle", 90);
            }
            if (v < SPEED_BIKE_MAX && sigma >= BUMPY_SIGMA) {
                return new Result("bike", 60);
            }
            return new Result("vehicle", v >= 5.0 ? 75 : 60);
        }

        if (stepping) return new Result("walking", 70);
        if (sigma < STILL_SIGMA) return new Result("still", 65);
        return new Result("lost_signal", 65);
    }

    private Result smooth() {
        Map<String, Integer> totals = new HashMap<>();
        for (Result r : recent) {
            totals.merge(r.label, r.confidence, Integer::sum);
        }
        String best = null;
        int bestTotal = -1;
        for (Map.Entry<String, Integer> e : totals.entrySet()) {
            if (e.getValue() > bestTotal) {
                best = e.getKey();
                bestTotal = e.getValue();
            }
        }
        return new Result(best, bestTotal / recent.size());
    }

    private void publish(Result result, long timestampMs) {
        if (stopped || result.label == null || result.confidence < MIN_CONFIDENCE_TO_RECORD) {
            return;
        }
        LOGGER.info("ACTIVITY recorded: " + result.label + " confidence " + result.confidence);
        if (!dbExecutor.isShutdown()) {
            dbExecutor.execute(() -> sensorLocalSource.saveActivityData(result.label, result.confidence, timestampMs, sessionId));
        }
    }
}