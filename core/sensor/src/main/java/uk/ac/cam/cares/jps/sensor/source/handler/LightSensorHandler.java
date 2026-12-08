package uk.ac.cam.cares.jps.sensor.source.handler;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Handles sensor events and data for the light sensor. This class extends {@link AbstractSensorHandler}
 * and manages the registration of sensor events, data collection,
 * and provides access to the collected data.
 *
 * The light sensor measures the ambient light level (illumination) in lux.
 */
public class LightSensorHandler extends AbstractSensorHandler {

    /**
     * Constructs a new LightSensorHandler.
     *
     * @param sensorManager The sensor manager used to access the light sensor.
     */
    private static final long REPEAT_INTERVAL_MS = 1000;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile float lastLux = Float.NaN;
    private final Runnable repeatLast = new Runnable() {
        @Override
        public void run() {
            if (!Float.isNaN(lastLux)) {
                addLux(lastLux);
            }
            handler.postDelayed(this, REPEAT_INTERVAL_MS);
        }
    };

    public LightSensorHandler(SensorManager sensorManager) {
        super(sensorManager, Sensor.TYPE_LIGHT);
        this.sensorName = "light";
    }

    /**
     * Handles changes in the light sensor values. This method captures the ambient light level in lux
     * and logs it along with the sensor name and timestamp.
     *
     * @param event The sensor event containing the new sensor readings.
     */
    @Override
    public void onSensorChanged(SensorEvent event) {
        float lux = event.values[0];
        if (Float.isNaN(lux) || Float.isInfinite(lux)) {
            return;
        }
        lastLux = lux;
        addLux(lux);
    }

    // The light sensor only reports on change, so repeat the last value periodically.
    @Override
    public void start(Integer samplingRate) {
        super.start(samplingRate);
        handler.removeCallbacks(repeatLast);
        handler.postDelayed(repeatLast, REPEAT_INTERVAL_MS);
    }

    @Override
    public void stop() {
        handler.removeCallbacks(repeatLast);
        super.stop();
    }

    private void addLux(float lux) {
        JSONObject dataPoint = new JSONObject();
        try {
            JSONObject values = new JSONObject();
            values.put("lux", lux);

            dataPoint.put("name", this.sensorName);
            dataPoint.put("time", System.currentTimeMillis());
            dataPoint.put("values", values);

            synchronized (sensorDataLock) {
                sensorData.put(dataPoint);
            }
        } catch (JSONException e) {
            e.printStackTrace();
        }
    }

    @Override
    public SensorType getSensorType() {
        return SensorType.LIGHT;
    }
}