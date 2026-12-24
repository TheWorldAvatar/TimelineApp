package uk.ac.cam.cares.jps.timeline.ui.manager;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import java.time.LocalDate;

import uk.ac.cam.cares.jps.sensor.ui.RecordingViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.TripAgentViewModel;

/**
 * Reloads the trajectory layer every {@link #INTERVAL_MS} while the timeline screen is visible.
 * Trips are processed by the trip agent's scheduler on the server, so the app only needs to fetch
 * the results. The trip agent is still requested once after a recording has been uploaded.
 */
public class AutoTripRunner implements DefaultLifecycleObserver {

    // keep in step with TRIP_SCHEDULER_INTERVAL_SECONDS of the trip agent
    public static final long INTERVAL_MS = 10 * 60 * 1000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh;
    private final Runnable tick = this::onTick;
    // the screen loads the layer itself when it opens
    private long lastRunMs = SystemClock.elapsedRealtime();
    private boolean isStarted = false;

    public AutoTripRunner(@NonNull LifecycleOwner owner,
                          @NonNull TripAgentViewModel tripAgentViewModel,
                          @NonNull RecordingViewModel recordingViewModel,
                          @NonNull Runnable refresh) {
        this.refresh = refresh;
        owner.getLifecycle().addObserver(this);
        recordingViewModel.getRecordingUploadCompletedAtMs().observe(owner, completedAtMs -> {
            if (completedAtMs == null || completedAtMs <= 0L) {
                return;
            }
            recordingViewModel.clearRecordingUploadCompleted();
            if (Boolean.TRUE.equals(recordingViewModel.getIsRecording().getValue())) {
                return;
            }
            lastRunMs = SystemClock.elapsedRealtime();
            tripAgentViewModel.requestPostRecordingTripAgent(LocalDate.now());
            if (isStarted) {
                scheduleNextTick();
            }
        });
    }

    @Override
    public void onStart(@NonNull LifecycleOwner owner) {
        isStarted = true;
        scheduleNextTick();
    }

    @Override
    public void onStop(@NonNull LifecycleOwner owner) {
        isStarted = false;
        handler.removeCallbacks(tick);
    }

    @Override
    public void onDestroy(@NonNull LifecycleOwner owner) {
        isStarted = false;
        handler.removeCallbacks(tick);
    }

    private void scheduleNextTick() {
        handler.removeCallbacks(tick);
        if (!isStarted) {
            return;
        }
        long wait = Math.max(0, lastRunMs + INTERVAL_MS - SystemClock.elapsedRealtime());
        handler.postDelayed(tick, wait);
    }

    private void onTick() {
        if (!isStarted) {
            return;
        }
        lastRunMs = SystemClock.elapsedRealtime();
        refresh.run();
        scheduleNextTick();
    }
}
