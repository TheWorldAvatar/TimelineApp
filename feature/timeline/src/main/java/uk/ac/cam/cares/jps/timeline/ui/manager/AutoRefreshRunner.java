package uk.ac.cam.cares.jps.timeline.ui.manager;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import java.time.LocalDate;

import uk.ac.cam.cares.jps.sensor.ui.RecordingViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.NormalBottomSheetViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.ScheduledExposureViewModel;

/**
 * Two jobs that run every {@link #INTERVAL_MS} while the timeline screen is visible:
 * <ul>
 * <li>reload the trajectory, to pick up trips processed by the trip agent's scheduler on the server;</li>
 * <li>calculate exposure, only while today is selected and no recording is in progress.</li>
 * </ul>
 * The app does not request trip processing itself.
 */
public class AutoRefreshRunner implements DefaultLifecycleObserver {

    // keep in step with TRIP_SCHEDULER_INTERVAL_SECONDS of the trip agent
    public static final long INTERVAL_MS = 10 * 60 * 1000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ScheduledExposureViewModel exposureViewModel;
    private final NormalBottomSheetViewModel bottomSheetViewModel;
    private final Runnable refresh;
    private final Runnable refreshTick = this::onRefreshTick;
    private final Runnable calculationTick = this::onCalculationTick;
    // the screen loads the layer itself when it opens
    private long lastRefreshMs = SystemClock.elapsedRealtime();
    private long lastCalculationMs = -INTERVAL_MS; // so the first start calculates immediately
    private boolean isStarted = false;
    private boolean isRecording;

    public AutoRefreshRunner(@NonNull LifecycleOwner owner,
                             @NonNull ScheduledExposureViewModel exposureViewModel,
                             @NonNull NormalBottomSheetViewModel bottomSheetViewModel,
                             @NonNull RecordingViewModel recordingViewModel,
                             @NonNull Runnable refresh) {
        this.exposureViewModel = exposureViewModel;
        this.bottomSheetViewModel = bottomSheetViewModel;
        this.refresh = refresh;
        this.isRecording = Boolean.TRUE.equals(recordingViewModel.getIsRecording().getValue());
        owner.getLifecycle().addObserver(this);
        recordingViewModel.getIsRecording().observe(owner, recording -> {
            boolean nowRecording = Boolean.TRUE.equals(recording);
            if (nowRecording == isRecording) {
                return;
            }
            isRecording = nowRecording;
            scheduleCalculation();
        });
        recordingViewModel.getRecordingUploadCompletedAtMs().observe(owner, completedAtMs -> {
            if (completedAtMs == null || completedAtMs <= 0L) {
                return;
            }
            recordingViewModel.clearRecordingUploadCompleted();
            // wait a full interval, so the server has time to process the new points into trips
            lastCalculationMs = SystemClock.elapsedRealtime();
            scheduleCalculation();
        });
    }

    @Override
    public void onStart(@NonNull LifecycleOwner owner) {
        isStarted = true;
        scheduleRefresh();
        scheduleCalculation();
    }

    @Override
    public void onStop(@NonNull LifecycleOwner owner) {
        stop();
    }

    @Override
    public void onDestroy(@NonNull LifecycleOwner owner) {
        stop();
    }

    private void stop() {
        isStarted = false;
        handler.removeCallbacks(refreshTick);
        handler.removeCallbacks(calculationTick);
    }

    private void scheduleRefresh() {
        handler.removeCallbacks(refreshTick);
        if (!isStarted) {
            return;
        }
        long wait = Math.max(0, lastRefreshMs + INTERVAL_MS - SystemClock.elapsedRealtime());
        handler.postDelayed(refreshTick, wait);
    }

    private void scheduleCalculation() {
        handler.removeCallbacks(calculationTick);
        if (!isStarted || isRecording) {
            return;
        }
        long wait = Math.max(0, lastCalculationMs + INTERVAL_MS - SystemClock.elapsedRealtime());
        handler.postDelayed(calculationTick, wait);
    }

    private void onRefreshTick() {
        lastRefreshMs = SystemClock.elapsedRealtime();
        refresh.run();
        scheduleRefresh();
    }

    private void onCalculationTick() {
        LocalDate selected = bottomSheetViewModel.selectedDate.getValue();
        if (LocalDate.now().equals(selected)) {
            lastCalculationMs = SystemClock.elapsedRealtime();
            exposureViewModel.calculate(selected);
            scheduleCalculation();
        } else {
            handler.postDelayed(calculationTick, INTERVAL_MS);
        }
    }
}
