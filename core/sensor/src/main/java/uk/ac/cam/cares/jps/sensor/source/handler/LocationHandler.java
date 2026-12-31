package uk.ac.cam.cares.jps.sensor.source.handler;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.GnssMeasurementRequest;
import android.location.GnssMeasurementsEvent;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.apache.log4j.Logger;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;


/**
 * Handles location updates and atmospheric pressure readings.
 *
 * NO GOOGLE SERVICES: this class only uses the Android platform (AOSP) APIs. There is no
 * dependency on com.google.android.gms, so the play-services-location artifact can be removed
 * from build.gradle (if nothing else in the app uses it).
 *
 * HOW RECORDING WORKS (platform fused provider, NO smoothing):
 *
 *   1. The ONLY location source is the platform fused provider (LocationManager.FUSED_PROVIDER,
 *      API 31+, so minSdk must be 31 or higher). The fused provider blends GPS, Wi-Fi and cell
 *      itself, so there is no separate GPS path. It is requested at a fixed rate
 *      (LOCATION_INTERVAL_MS = 2 s) with no minimum distance, so stationary fixes keep arriving.
 *   2. Every fix that passes the gates becomes the "last good fix". A large jump that is too fast,
 *      or unsupported by speed while satellites are lacking, is held back until later fixes
 *      agree with it (see JumpFilter).
 *   3. A ticker records the last good fix on every tick. If a new good fix arrived since the
 *      previous tick, that is a fresh point; if not (bad fixes, tunnel, underground), the last
 *      good fix is recorded again (a "held" point), so the track has no gaps.
 *   4. The ticker's interval is ADAPTIVE, driven by the GnssStatus satellite count:
 *        - satellites in use  -> record every RECORD_INTERVAL_NORMAL_MS   (3 s)
 *        - no satellites      -> record every RECORD_INTERVAL_NO_SATS_MS  (2 min)
 *      Going down to the slow rate is debounced (SATS_LOST_DEBOUNCE_MS). Going back up to the
 *      fast rate is immediate: the GnssStatus callback reschedules the ticker the moment
 *      satellites return, so a recovery is never delayed by a pending 2 minute wait.
 *   5. Fixes are recorded exactly as the provider reported them: no filtering, smoothing or
 *      prediction.
 *
 * The GnssStatus callback does two jobs: diagnostics (satellites used / signal strength) and
 * driving the adaptive record rate.
 *
 * MOCK LOCATION MODE (testing only):
 *   Call setUseMockLocation(true) to test with a mock location app (Developer options ->
 *   "Select mock location app"). In mock mode:
 *     - the handler listens on every provider in MOCK_PROVIDERS (a mock app may inject into
 *       GPS, network or fused),
 *     - only fixes where Location.isMock() is true are accepted,
 *     - the accuracy, stale-first-fix and stationary gates are bypassed (mock apps often send
 *       no accuracy, a wrong elapsedRealtimeNanos, or zero speed),
 *     - the satellite-based adaptive rate is disabled (always 3 s recording), because mock
 *       fixes do not create real satellites,
 *     - full-tracking GNSS measurements are not requested.
 *   With the toggle off (default) behaviour is identical to the normal real-GPS version.
 *
 * CHANGES vs the Google fused version:
 *   - FusedLocationProviderClient, LocationRequest (gms), LocationCallback and the one-shot
 *     getCurrentLocation() request are gone. The first fix now comes from the normal location
 *     stream (the first-fix freshness guard still applies).
 *   - minDistance is 0 (the very old raw-GPS version used 2 m, which suppresses callbacks while
 *     you are standing still).
 *   - High-accuracy fused requests and the GNSS callbacks need ACCESS_FINE_LOCATION. Coarse-only
 *     permission would throw a SecurityException, so the permission check requires fine location.
 *   - FUSED_PROVIDER is a platform API, so there is no gms dependency. On a stock phone it is
 *     backed by Google's location service. On a de-Googled phone it may be absent, in which case
 *     no fixes are delivered and an error is logged.
 *   - GPS_PROVIDER and the network provider are deliberately NOT used directly (except in mock
 *     mode).
 */
public class LocationHandler implements SensorHandler, SensorEventListener {
    private Context context;
    private LocationManager locationManager; // Location fixes + GnssStatus (diagnostics + adaptive rate)
    private SensorManager sensorManager;
    private Sensor pressureSensor;
    private float currentPressure = SensorManager.PRESSURE_STANDARD_ATMOSPHERE;
    private JSONArray locationData;
    private int mslConstant; // Mean sea level pressure constant for altitude calculations
    private Logger LOGGER = Logger.getLogger(LocationHandler.class);
    private boolean isRunning = false;
    private final Object sensorDataLock = new Object(); // Lock object for synchronization

    // ------------------------------------------------------------------------------------------
    // MOCK LOCATION (testing only)
    // ------------------------------------------------------------------------------------------

    // true = accept fixes from a mock location app. Default false (real GPS).
    private volatile boolean useMockLocation = false;

    // Providers a mock app might inject into. Edit to match your mock app.
    private static final String[] MOCK_PROVIDERS = {
            LocationManager.GPS_PROVIDER,
            LocationManager.FUSED_PROVIDER,
            LocationManager.NETWORK_PROVIDER
    };

    // ------------------------------------------------------------------------------------------
    // TUNING CONSTANTS
    // ------------------------------------------------------------------------------------------

    // Fixes worse than this (metres) are ignored entirely.
    private static final float MAX_ACCEPTABLE_ACCURACY_M = 100f;

    // The very first fix of a session must be this fresh (ms), so a stale cached fix can't start it.
    private static final long MAX_FIRST_FIX_AGE_MS = 5000;

    // Any later fix older than this (ms) when delivered is a cached one and is ignored.
    private static final long MAX_FIX_AGE_MS = 10_000;

    // A last good fix older than this (ms) is logged as "held" rather than fresh. Logging only;
    // it doesn't change what gets recorded. (Only logged while satellites are in use: with no
    // satellites, a held fix is expected and logging it every tick would be noise.)
    private static final long HELD_AFTER_MS = 5000;

    // How often the location provider is asked for fixes (ms). FIXED: never changes with
    // satellite state.
    private static final long LOCATION_INTERVAL_MS = 2000;

    // Minimum distance between location updates (metres). 0 = deliver an update every interval
    // even when stationary.
    private static final float LOCATION_MIN_DISTANCE_M = 0f;

    // How often a point is recorded while satellites are visible (ms).
    private static final long RECORD_INTERVAL_NORMAL_MS = 3000;

    // How often a point is recorded while no satellites are in use (ms) = 2 minutes.
    private static final long RECORD_INTERVAL_NO_SATS_MS = 2 * 60 * 1000;

    // Fewer satellites than this "used in fix" counts as "no satellites".
    private static final int MIN_SATS_USED = 4;
    private static final float STATIONARY_RADIUS_M = 15f;

    // Satellites must stay below MIN_SATS_USED this long (ms) before switching to the slow rate.
    // Stops a brief dip (a bridge, a row of tall buildings) from dropping us to 2 minute points.
    private static final long SATS_LOST_DEBOUNCE_MS = 10_000;

    // ------------------------------------------------------------------------------------------
    // STATE (guarded by sensorDataLock)
    // ------------------------------------------------------------------------------------------

    // Most recent fix of any quality (diagnostics only).
    private Location latestLocation;
    private long latestReceivedMs;

    // Holds back stray fixes far from the last good one.
    private final JumpFilter jumpFilter = new JumpFilter();

    // Most recent fix that passed the gates. Re-recorded every tick until a newer one arrives.
    private Location lastGoodFix;

    // True while the LocationListener is registered with LocationManager.
    private boolean locationListenerRegistered = false;

    // === GNSS STATE: updated by the GnssStatus callback ===
    private volatile int satsVisible = -1;
    private volatile int satsUsed = -1;
    private volatile float avgCn0 = -1;
    private boolean gnssCallbackRegistered = false;

    private GnssMeasurementsEvent.Callback gnssMeasurementsCallback;
    private boolean gnssMeasurementsRegistered = false;

    // === ADAPTIVE RATE STATE ===
    // true while we are in the slow (2 min) recording mode.
    // Only touched on the main thread (the ticker and the GnssStatus callback both run on
    // locationRecordHandler), but volatile for safety.
    private volatile boolean noSatsMode = false;
    // elapsedRealtime when satsUsed first dropped below MIN_SATS_USED; 0 = satellites are fine.
    private long noGnssSinceMs = 0;

    // ------------------------------------------------------------------------------------------
    // MOCK TOGGLE
    // ------------------------------------------------------------------------------------------

    /**
     * Turns mock location mode on or off. Safe to call before start() or while running; if the
     * handler is running, the providers are re-registered for the new mode and the session state
     * is reset.
     *
     * Intended for debug builds only, e.g.
     * handler.setUseMockLocation(BuildConfig.DEBUG && prefs.getBoolean("use_mock_location", false));
     */
    public void setUseMockLocation(boolean enabled) {
        if (this.useMockLocation == enabled) {
            return;
        }
        this.useMockLocation = enabled;
        LOGGER.info("LOCATION: mock mode " + (enabled ? "ON" : "OFF"));

        if (isRunning) {
            Runnable applyChange = () -> {
                if (!isRunning) {
                    return;
                }
                if (locationListenerRegistered) {
                    locationManager.removeUpdates(locationListener);
                    locationListenerRegistered = false;
                }
                synchronized (sensorDataLock) {
                    latestLocation = null;
                    lastGoodFix = null;
                    jumpFilter.reset();
                }
                noSatsMode = false;
                noGnssSinceMs = 0;
                stopFullTrackingGnss();
                if (!useMockLocation) {
                    startFullTrackingGnss();
                }
                startProviderUpdates();
            };
            if (Looper.myLooper() == Looper.getMainLooper()) {
                applyChange.run();
            } else {
                locationRecordHandler.post(applyChange);
            }
        }
    }

    public boolean isUseMockLocation() {
        return useMockLocation;
    }

    // ------------------------------------------------------------------------------------------
    // LOCATION LISTENER (platform LocationManager, no Google services)
    // ------------------------------------------------------------------------------------------

    /**
     * Receives every fix from the registered provider(s) and passes it to the common gate.
     *
     * The empty onStatusChanged / onProviderEnabled / onProviderDisabled are required on older
     * Android versions, where these methods are abstract and a missing implementation would crash
     * with AbstractMethodError when the framework calls them.
     */
    private final LocationListener locationListener = new LocationListener() {
        @Override
        public void onLocationChanged(@NonNull Location location) {
            handleIncomingFix(location, location.getProvider());
        }

        @Override
        public void onProviderEnabled(@NonNull String provider) {
            LOGGER.info("LOCATION: provider enabled: " + provider);
        }

        @Override
        public void onProviderDisabled(@NonNull String provider) {
            LOGGER.warn("LOCATION: provider disabled: " + provider
                    + " (location switched off in system settings?)");
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onStatusChanged(String provider, int status, Bundle extras) {
            // Deprecated since API 29 and never called on Android Q+. Kept empty for old devices.
        }
    };

    private final GnssStatus.Callback gnssStatusCallback = new GnssStatus.Callback() {
        @Override
        public void onSatelliteStatusChanged(@NonNull GnssStatus status) {
            int used = 0;
            float cn0Sum = 0;
            for (int i = 0; i < status.getSatelliteCount(); i++) {
                if (status.usedInFix(i)) {
                    used++;
                    cn0Sum += status.getCn0DbHz(i);
                }
            }
            satsVisible = status.getSatelliteCount();
            satsUsed = used;
            avgCn0 = used > 0 ? cn0Sum / used : 0;

            // FAST RECOVERY: this callback is delivered on locationRecordHandler (see
            // registerGnssStatusCallback in startLocationUpdates), so we are on the same thread
            // as the ticker. If satellites are back while in slow mode, leave slow mode and
            // restart the ticker right now instead of waiting out the remaining 2 minutes.
            // (Not used in mock mode: the slow mode never engages there.)
            if (isRunning && !useMockLocation && noSatsMode && used >= MIN_SATS_USED) {
                noSatsMode = false;
                noGnssSinceMs = 0;
                LOGGER.info("LOCATION GNSS RECOVERED: satsUsed=" + used + "/" + satsVisible
                        + ", back to " + (RECORD_INTERVAL_NORMAL_MS / 1000) + "s recording");
                locationRecordHandler.removeCallbacks(locationRecordRunnable);
                locationRecordHandler.post(locationRecordRunnable); // records immediately
            }
        }
    };

    /** A fix and when it arrived, on the monotonic clock. */
    public static class ReceivedFix {
        public final Location location;
        public final long receivedMs;

        ReceivedFix(Location location, long receivedMs) {
            this.location = location;
            this.receivedMs = receivedMs;
        }
    }

    /**
     * Latest incoming fix, including ones the stationary guard did not record, or null if it is
     * too old or inaccurate. Age is counted from arrival, as mock fixes often carry invalid
     * timestamps; their accuracy is not checked either. Used by the activity classifier.
     */
    public ReceivedFix getLatestReceivedFix(long maxAgeMs, float maxAccuracyM) {
        synchronized (sensorDataLock) {
            if (latestLocation == null
                    || SystemClock.elapsedRealtime() - latestReceivedMs > maxAgeMs) {
                return null;
            }
            boolean usable = useMockLocation || (latestLocation.hasAccuracy()
                    && latestLocation.getAccuracy() <= maxAccuracyM);
            return usable ? new ReceivedFix(latestLocation, latestReceivedMs) : null;
        }
    }

    /** Age of a fix in ms, on the monotonic clock (immune to wall-clock changes). */
    private long fixAgeMs(Location l) {
        return (SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1_000_000;
    }

    /** DIAGNOSTICS: one-line description of a fix's quality, age, and the current GNSS state. */
    private String describeFix(Location l) {
        return "provider=" + l.getProvider()
                + " mock=" + l.isMock()
                + " acc=" + (l.hasAccuracy() ? l.getAccuracy() : -1)
                + " ageMs=" + fixAgeMs(l)
                + " sats=" + satsUsed + "/" + satsVisible
                + " cn0=" + avgCn0;
    }

    // ------------------------------------------------------------------------------------------
    // INCOMING FIXES
    // ------------------------------------------------------------------------------------------

    /**
     * Single entry point for every incoming fix.
     *
     * Applies the accuracy gate, the first-fix freshness guard and the stationary guard. A fix
     * that passes becomes the new last good fix; one that fails is only logged and the previous
     * good fix stays in place.
     *
     * In mock mode only mock fixes are accepted and the accuracy / stale / stationary gates are
     * bypassed.
     *
     * Safe to call from any thread.
     */
    private void handleIncomingFix(Location location, String source) {
        if (location == null) {
            return;
        }

        // In mock mode only accept mock fixes, so real ones don't mix in.
        if (useMockLocation && !location.isMock()) {
            LOGGER.info("LOCATION GATE: ignoring non-mock fix from " + source);
            return;
        }

        boolean good = useMockLocation
                || (location.hasAccuracy() && location.getAccuracy() <= MAX_ACCEPTABLE_ACCURACY_M);

        String verdict;
        synchronized (sensorDataLock) {
            latestLocation = location;
            latestReceivedMs = SystemClock.elapsedRealtime();

            if (!good) {
                verdict = "REJECTED(accuracy)";
            } else if (!useMockLocation
                    && lastGoodFix == null
                    && fixAgeMs(location) > MAX_FIRST_FIX_AGE_MS) {
                verdict = "REJECTED(stale first fix)";
            } else if (!useMockLocation && fixAgeMs(location) > MAX_FIX_AGE_MS) {
                verdict = "REJECTED(stale fix)";
            } else if (!useMockLocation
                    && satsUsed >= MIN_SATS_USED
                    && location.hasSpeed()
                    && location.getSpeed() < 0.8f
                    && lastGoodFix != null
                    && location.distanceTo(lastGoodFix)
                            < Math.max(STATIONARY_RADIUS_M, location.getAccuracy())) {
                // Slow and still close by: keep the previous good position. A slow walk that has
                // left this radius is accepted, so it does not freeze into one place.
                verdict = "REJECTED(STATIONARY)";
                jumpFilter.stillThere(location.getElapsedRealtimeNanos() / 1_000_000);
            } else if (!useMockLocation && !jumpFilter.accept(
                    location.getLatitude(), location.getLongitude(), location.getAccuracy(),
                    location.getElapsedRealtimeNanos() / 1_000_000,
                    location.hasSpeed() ? location.getSpeed() : -1f,
                    satsUsed >= 0 && satsUsed < MIN_SATS_USED)) {
                verdict = "REJECTED(unconfirmed jump)";
            } else {
                lastGoodFix = location;
                verdict = "accepted";
            }
        }

        String line = "LOCATION GATE: " + verdict + " fix from " + source + " " + describeFix(location)
                + " lat=" + location.getLatitude()
                + " lon=" + location.getLongitude()
                + " spd=" + (location.hasSpeed() ? location.getSpeed() : -1)
                + " brg=" + (location.hasBearing() ? location.getBearing() : -1)
                + " tNs=" + location.getElapsedRealtimeNanos();
        if (verdict.equals("accepted")) {
            LOGGER.info(line);
        } else {
            LOGGER.warn(line);
        }
    }

    // ------------------------------------------------------------------------------------------
    // ADAPTIVE TICKER: records one point per tick, tick length depends on satellite visibility
    // ------------------------------------------------------------------------------------------

    private final Handler locationRecordHandler =
            new Handler(Looper.getMainLooper());

    private final Runnable locationRecordRunnable =
            new Runnable() {
                @Override
                public void run() {

                    if (!isRunning) {
                        return;
                    }

                    // --- 1. Decide the mode for the NEXT interval, from the satellite count ---
                    updateRecordingMode();

                    // --- 2. Record the last good fix (always, in both modes) ---
                    Location toRecord;
                    Location rawLatest;

                    synchronized (sensorDataLock) {
                        toRecord = lastGoodFix;
                        rawLatest = latestLocation;
                    }

                    // DIAGNOSTICS: shows the raw latest fix, even if it was rejected.
                    LOGGER.info("LOCATION DIAG tick: "
                            + (rawLatest != null ? describeFix(rawLatest) : "no fix yet")
                            + " mode=" + (noSatsMode ? "NO_SATS" : "NORMAL")
                            + (useMockLocation ? " (MOCK)" : ""));

                    if (toRecord != null) {
                        long age = fixAgeMs(toRecord);
                        if (!useMockLocation && !noSatsMode && age > HELD_AFTER_MS) {
                            LOGGER.warn("LOCATION: no new good fix for " + (age / 1000)
                                    + "s, re-recording last good fix");
                        }
                        recordLocation(toRecord);
                    } else {
                        LOGGER.warn("LOCATION: no good fix yet since session start, nothing to record");
                    }

                    // --- 3. Schedule the next tick at the rate for the current mode ---
                    locationRecordHandler.postDelayed(this,
                            noSatsMode ? RECORD_INTERVAL_NO_SATS_MS : RECORD_INTERVAL_NORMAL_MS);
                }
            };

    /**
     * Switches into the slow (no satellites) mode once satellites have been missing for
     * SATS_LOST_DEBOUNCE_MS. Switching back is done by the GnssStatus callback so it is instant.
     *
     * In mock mode the slow mode is disabled: mock fixes don't create real satellites, so the
     * satellite count says nothing about whether the (mock) track is healthy.
     *
     * If the GnssStatus callback is not registered (e.g. fine location permission missing) we
     * have no satellite information at all, so we stay in normal mode rather than slowing down
     * on the strength of a satsUsed value that will never update.
     */
    private void updateRecordingMode() {
        if (useMockLocation) {
            noSatsMode = false;
            noGnssSinceMs = 0;
            return;
        }

        if (!gnssCallbackRegistered) {
            return;
        }

        long nowMs = SystemClock.elapsedRealtime();

        if (satsUsed >= MIN_SATS_USED) {
            noGnssSinceMs = 0;
            return;
        }

        if (noGnssSinceMs == 0) {
            noGnssSinceMs = nowMs;
        }

        long lostForMs = nowMs - noGnssSinceMs;
        if (!noSatsMode && lostForMs >= SATS_LOST_DEBOUNCE_MS) {
            noSatsMode = true;
            LOGGER.error("LOCATION GNSS ALERT: satsUsed=" + satsUsed + "/" + satsVisible
                    + " for " + (lostForMs / 1000) + "s, no usable GPS lock. "
                    + "Switching to " + (RECORD_INTERVAL_NO_SATS_MS / 1000) + "s recording.");
        }
    }

    /**
     * Constructs a LocationHandler with a specified context and initializes location and pressure sensors.
     *
     * @param context The application context used for accessing system services.
     */
    public LocationHandler(Context context) {
        this.context = context;
        this.sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        this.pressureSensor = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE);
        this.locationManager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        this.locationData = new JSONArray();
        this.mslConstant = 1006;
    }

    /** The location providers and the GNSS callbacks all require ACCESS_FINE_LOCATION. */
    private boolean hasFineLocationPermission() {
        return ActivityCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    // ------------------------------------------------------------------------------------------
    // PROVIDER REGISTRATION
    // ------------------------------------------------------------------------------------------

    /**
     * Continuous updates at LOCATION_INTERVAL_MS (2 s). Normal mode: the platform fused provider
     * only. Mock mode: every provider in MOCK_PROVIDERS that exists on the device. The interval
     * is deliberately NOT adapted to satellite visibility, so this is requested once per session
     * and never restarted (except when the mock toggle changes).
     *
     * Delivered on the main thread, the same thread as the ticker and the GnssStatus callback.
     */
    private void startProviderUpdates() {

        if (!hasFineLocationPermission()) {
            LOGGER.warn("LOCATION: fine location permission not granted, updates not started");
            return;
        }

        if (locationListenerRegistered) {
            return;
        }

        String[] providers = useMockLocation
                ? MOCK_PROVIDERS
                : new String[]{LocationManager.FUSED_PROVIDER};

        LocationRequest request = new LocationRequest.Builder(LOCATION_INTERVAL_MS)
                .setMinUpdateIntervalMillis(LOCATION_INTERVAL_MS)
                .setMinUpdateDistanceMeters(LOCATION_MIN_DISTANCE_M)
                .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
                .build();

        boolean anyRegistered = false;
        for (String provider : providers) {
            if (!locationManager.hasProvider(provider)) {
                LOGGER.warn("LOCATION: provider not present: " + provider);
                continue;
            }

            if (!locationManager.isProviderEnabled(provider)) {
                // Still register: the listener starts receiving fixes as soon as the user turns
                // location on, and onProviderEnabled() logs it.
                LOGGER.warn("LOCATION: provider currently disabled in system settings: " + provider);
            }

            try {
                locationManager.requestLocationUpdates(
                        provider,
                        request,
                        ContextCompat.getMainExecutor(context),
                        locationListener);
                anyRegistered = true;
                LOGGER.info("LOCATION: continuous updates started on " + provider
                        + ", interval=" + LOCATION_INTERVAL_MS + "ms"
                        + (useMockLocation ? " (MOCK MODE)" : ""));
            } catch (SecurityException e) {
                LOGGER.warn("LOCATION: could not register on " + provider
                        + " (fine location missing?)", e);
            } catch (IllegalArgumentException e) {
                LOGGER.error("LOCATION: provider not available: " + provider, e);
            }
        }

        locationListenerRegistered = anyRegistered;
        if (!anyRegistered) {
            LOGGER.error("LOCATION: no location provider could be registered, no location updates");
        }
    }

    // ------------------------------------------------------------------------------------------
    // START / STOP
    // ------------------------------------------------------------------------------------------

    /**
     * Starts location and pressure data updates. Requires fine location permission to function properly.
     */
    @Override
    public void start() {
        startLocationUpdates();
    }

    // Overloaded start method that takes an Integer parameter
    public void start(Integer integer) {
        startLocationUpdates();
    }

    private void startLocationUpdates() {

        LOGGER.info("LOCATION: startLocationUpdates() called");

        if (isRunning) {
            LOGGER.info("LOCATION: already running — ignoring duplicate start (likely a resumed session)");
            return;
        }

        if (!hasFineLocationPermission()) {
            LOGGER.warn("LOCATION: fine location permission not granted");
            return;
        }

        isRunning = true;

        // Start every session from scratch, so nothing from a previous session can be recorded
        // as if it were current.
        synchronized (sensorDataLock) {
            latestLocation = null;
            lastGoodFix = null;
            jumpFilter.reset();
        }
        noGnssSinceMs = 0;
        noSatsMode = false; // every session starts in normal (3 s) mode

        LOGGER.info("LOCATION: handler is now running" + (useMockLocation ? " (MOCK MODE)" : ""));

        // Satellite count / signal strength. Requires ACCESS_FINE_LOCATION.
        // The callback is delivered on locationRecordHandler (main looper), the same thread as
        // the ticker, so the mode flag is never touched from two threads at once.
        try {
            locationManager.registerGnssStatusCallback(gnssStatusCallback, locationRecordHandler);
            gnssCallbackRegistered = true;
        } catch (SecurityException e) {
            LOGGER.warn("LOCATION DIAG: could not register GnssStatus callback (fine location missing?)", e);
        }

        startFullTrackingGnss();
        startProviderUpdates();

        locationRecordHandler.post(locationRecordRunnable);

        if (pressureSensor != null) {
            sensorManager.registerListener(
                    this,
                    pressureSensor,
                    SensorManager.SENSOR_DELAY_NORMAL
            );
        }
    }

    /**
     * Asks the GNSS chip to stay fully on (no duty cycling) while we are recording, so a
     * duty-cycled chip can't leave long gaps between fixes. Platform API (31+), no Google
     * services involved. Skipped in mock mode (no real GNSS involved).
     */
    private void startFullTrackingGnss() {
        if (useMockLocation || !hasFineLocationPermission() || gnssMeasurementsRegistered) {
            return;
        }

        gnssMeasurementsCallback = new GnssMeasurementsEvent.Callback() {
            @Override
            public void onGnssMeasurementsReceived(GnssMeasurementsEvent event) {
                // Intentionally empty. Registering with full tracking is the point.
            }
        };

        GnssMeasurementRequest request = new GnssMeasurementRequest.Builder()
                .setFullTracking(true)
                .build();

        try {
            gnssMeasurementsRegistered = locationManager.registerGnssMeasurementsCallback(
                    request,
                    ContextCompat.getMainExecutor(context),
                    gnssMeasurementsCallback);
            LOGGER.info("LOCATION: full-tracking GNSS measurements registered=" + gnssMeasurementsRegistered);
        } catch (SecurityException e) {
            LOGGER.warn("LOCATION: could not register GNSS measurements", e);
        }
    }

    private void stopFullTrackingGnss() {
        if (gnssMeasurementsRegistered && gnssMeasurementsCallback != null) {
            locationManager.unregisterGnssMeasurementsCallback(gnssMeasurementsCallback);
        }
        gnssMeasurementsRegistered = false;
        gnssMeasurementsCallback = null;
    }


    /**
     * Stops location and pressure data updates.
     */
    @Override
    public void stop() {
        isRunning = false;

        sensorManager.unregisterListener(this);

        locationRecordHandler.removeCallbacks(locationRecordRunnable);

        if (locationListenerRegistered) {
            // Removes the listener from every provider it was registered on.
            locationManager.removeUpdates(locationListener);
            locationListenerRegistered = false;
        }

        // Stop GNSS status updates and reset the cached values and adaptive-rate state
        if (gnssCallbackRegistered) {
            locationManager.unregisterGnssStatusCallback(gnssStatusCallback);
            gnssCallbackRegistered = false;
        }
        stopFullTrackingGnss();
        satsVisible = -1;
        satsUsed = -1;
        avgCn0 = -1;
        noSatsMode = false;
        noGnssSinceMs = 0;

        synchronized (sensorDataLock) {
            latestLocation = null;
            lastGoodFix = null;   // forget the track when the session ends
            jumpFilter.reset();
        }

        LOGGER.info("LOCATION: handler stopped");
    }


    /**
     * Callback for sensor data changes, specifically for the atmospheric pressure sensor.
     *
     * @param event The sensor event containing the new readings.
     */
    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_PRESSURE) {
            currentPressure = event.values[0];
        }
    }

    // ------------------------------------------------------------------------------------------
    // RECORDING
    // ------------------------------------------------------------------------------------------

    /**
     * Adds one point to the memory buffer, exactly as the provider reported it. The same
     * Location may be recorded on several ticks in a row when no newer good fix exists (a "held"
     * point); each record still gets its own "time".
     */
    private void recordLocation(Location loc) {
        LOGGER.info("LOCATION RECORD: adding location to memory buffer");

        LOGGER.info(
                "LOCATION RECORD: lat=" + loc.getLatitude()
                        + ", lon=" + loc.getLongitude()
                        + ", accuracy=" + (loc.hasAccuracy() ? loc.getAccuracy() : -1)
                        + ", speed=" + (loc.hasSpeed() ? loc.getSpeed() : -1)
                        + ", bearing=" + (loc.hasBearing() ? loc.getBearing() : -1)
        );

        synchronized (sensorDataLock) {
            double altitude = SensorManager.getAltitude(mslConstant, currentPressure);

            try {
                JSONObject locationObject = new JSONObject();
                locationObject.put("name", "location");
                // "time" is the RECORDING time (now), not the time of the fix.
                locationObject.put("time", System.currentTimeMillis());
                JSONObject values = new JSONObject();
                values.put("latitude", loc.getLatitude());
                values.put("longitude", loc.getLongitude());
                values.put("altitude", altitude);
                values.put("speed", loc.hasSpeed() ? loc.getSpeed() : 0.0);
                values.put("bearing", loc.hasBearing() ? loc.getBearing() : 0.0);
                // Mock fixes may carry no accuracy; getAccuracy() returns 0.0 in that case.
                values.put("horizontalAccuracy", loc.getAccuracy());

                // Optional keys are only written when the fix has them. Ingestion should tolerate
                // their absence.
                if (loc.hasSpeedAccuracy()) {
                    values.put("speedAccuracy", loc.getSpeedAccuracyMetersPerSecond());
                }
                if (loc.hasBearingAccuracy()) {
                    values.put("bearingAccuracy", loc.getBearingAccuracyDegrees());
                }
                if (loc.hasVerticalAccuracy()) {
                    values.put("verticalAccuracy", loc.getVerticalAccuracyMeters());
                }

                // OPTIONAL DIAGNOSTICS in the persisted data. Uncomment only if your backend /
                // knowledge-graph ingestion tolerates extra keys.
                // values.put("satsUsed", satsUsed);
                // values.put("satsVisible", satsVisible);
                // values.put("avgCn0", avgCn0);
                // values.put("noSatsMode", noSatsMode);
                // values.put("mock", useMockLocation);

                locationObject.put("values", values);
                locationData.put(locationObject);

            } catch (JSONException e) {
                e.printStackTrace();
            }
        }
    }

    /**
     * Clears the stored sensor data.
     */
    @Override
    public void clearSensorData() {
        LOGGER.info("LOCATION DATA CLEARED: memory buffer flushed");
        synchronized (sensorDataLock) {
            locationData = new JSONArray();
        }
    }

    /**
     * Retrieves the collected location data.
     *
     * @return A {@link JSONArray} containing structured JSON objects of the location data.
     */
    @Override
    public JSONArray getSensorData() {
        synchronized (sensorDataLock) {
            LOGGER.info(
                    "LOCATION DATA READ: returning "
                            + locationData.length()
                            + " records"
            );

            try {
                return new JSONArray(locationData.toString());
            } catch (JSONException e) {
                throw new RuntimeException(e);
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // Not needed to implement
    }

    @Override
    public String getSensorName() {
        return "location";
    }

    @Override
    public Boolean isRunning() {
        return isRunning;
    }

    @Override
    public SensorType getSensorType() {
        return SensorType.LOCATION;
    }

    @Override
    public Object getSensorDataLock() {
        return sensorDataLock;
    }

}