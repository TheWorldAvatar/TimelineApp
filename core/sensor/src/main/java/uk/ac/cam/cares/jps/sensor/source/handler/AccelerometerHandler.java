package uk.ac.cam.cares.jps.sensor.source.handler;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorManager;
import android.os.SystemClock;

/**
 * Handles accelerometer sensor data collection and events. This class extends {@link AbstractSensorHandler}
 * and utilizes the framework provided by the abstract class
 * to manage sensor registration, data collection, and event handling.
 * <p>
 * Samples are throttled to about 5 Hz: the activity classifier registers its own faster
 * accelerometer listener, which can make this handler receive events at the faster rate too.
 */
public class AccelerometerHandler extends AbstractSensorHandler {

    private static final long MIN_INTERVAL_MS = 200; // ~5 Hz
    private long lastKeptMs = 0;

    /**
     * Constructs an AccelerometerHandler for managing accelerometer sensor data.
     *
     * @param sensorManager The system's sensor service manager used to access the accelerometer.
     */
    public AccelerometerHandler(SensorManager sensorManager) {
        super(sensorManager, Sensor.TYPE_ACCELEROMETER);
        this.sensorName = "accelerometer";
    }

    @Override
    public SensorType getSensorType() {
        return SensorType.ACCELEROMETER;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        // Monotonic clock, so wall-clock changes cannot stall the throttle.
        long now = SystemClock.elapsedRealtime();
        if (now - lastKeptMs < MIN_INTERVAL_MS) return;
        lastKeptMs = now;
        super.onSensorChanged(event);
    }
}
