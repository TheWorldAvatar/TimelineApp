package uk.ac.cam.cares.jps.timeline.ui.manager;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

/**
 * Reloads the trajectory every {@link #INTERVAL_MS} while the timeline screen is visible, to pick up
 * trips processed by the trip agent's scheduler on the server. The app requests neither trip
 * processing nor exposure calculation itself.
 */
public class AutoRefreshRunner implements DefaultLifecycleObserver {

    // keep in step with TRIP_SCHEDULER_INTERVAL_SECONDS of the trip agent
    public static final long INTERVAL_MS = 10 * 60 * 1000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh;
    private final Runnable refreshTick = this::onRefreshTick;
    // the screen loads the layer itself when it opens
    private long lastRefreshMs = SystemClock.elapsedRealtime();
    private boolean isStarted = false;

    public AutoRefreshRunner(@NonNull LifecycleOwner owner, @NonNull Runnable refresh) {
        this.refresh = refresh;
        owner.getLifecycle().addObserver(this);
    }

    @Override
    public void onStart(@NonNull LifecycleOwner owner) {
        isStarted = true;
        scheduleRefresh();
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
    }

    private void scheduleRefresh() {
        handler.removeCallbacks(refreshTick);
        if (!isStarted) {
            return;
        }
        long wait = Math.max(0, lastRefreshMs + INTERVAL_MS - SystemClock.elapsedRealtime());
        handler.postDelayed(refreshTick, wait);
    }

    private void onRefreshTick() {
        lastRefreshMs = SystemClock.elapsedRealtime();
        refresh.run();
        scheduleRefresh();
    }
}
