package uk.ac.cam.cares.jps.timeline.viewmodel;

import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.apache.log4j.Logger;

import java.util.concurrent.atomic.AtomicInteger;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import uk.ac.cam.cares.jps.data.ExposureFeatureInfoRepository;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

@HiltViewModel
public class ExposureFeatureInfoViewModel extends ViewModel {

    private static final Logger LOGGER = Logger.getLogger(ExposureFeatureInfoViewModel.class);

    private static final int MAX_RETRIES = 1;             // attempts = 1 + MAX_RETRIES
    private static final long BASE_BACKOFF_MS = 8_000L;   // 2 s, then 4 s

    /**
     * A reply together with the time window it was requested for. The window lets the UI discard a late reply
     * that belongs to a segment the user has already moved away from (before, any reply was matched against
     * whichever segment happened to be selected when it arrived).
     */
    public static class TimelineResult {
        public final long lowerbound;
        public final long upperbound;
        public final String json;

        TimelineResult(long lowerbound, long upperbound, String json) {
            this.lowerbound = lowerbound;
            this.upperbound = upperbound;
            this.json = json;
        }
    }

    private final ExposureFeatureInfoRepository exposureFeatureInfoRepository;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger activeRequestId = new AtomicInteger(0);

    private final MutableLiveData<TimelineResult> _timelineResults = new MutableLiveData<>();
    private final MutableLiveData<Throwable> _error = new MutableLiveData<>();

    public LiveData<TimelineResult> timelineResults = _timelineResults;
    public LiveData<Throwable> error = _error;

    @Inject
    public ExposureFeatureInfoViewModel(ExposureFeatureInfoRepository exposureFeatureInfoRepository) {
        this.exposureFeatureInfoRepository = exposureFeatureInfoRepository;
    }

    /** Synchronous: the last reply stored for this window in this session, or null. Safe to call on the main thread. */
    public String getCachedTimelineResults(long lowerbound, long upperbound) {
        return exposureFeatureInfoRepository.getCachedTimelineResults(lowerbound, upperbound);
    }

    public void invalidateTimelineResults(long lowerbound, long upperbound) {
        exposureFeatureInfoRepository.invalidate(lowerbound, upperbound);
    }

    public void getTimelineResults(long lowerbound, long upperbound) {
        final int requestId = activeRequestId.incrementAndGet();
        mainHandler.removeCallbacksAndMessages(null);
        _error.postValue(null);
        fetchWithRetry(lowerbound, upperbound, 0, requestId);
    }

    /** Cancels any scheduled retries and ignores callbacks from in-flight requests. */
    public void cancelPendingRequests() {
        activeRequestId.incrementAndGet();
        mainHandler.removeCallbacksAndMessages(null);
        _error.postValue(null);
    }

    private void fetchWithRetry(long lowerbound, long upperbound, int attemptNumber, int requestId) {
        if (requestId != activeRequestId.get()) {
            return;
        }

        exposureFeatureInfoRepository.getTimelineResults(lowerbound, upperbound, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                if (requestId != activeRequestId.get()) {
                    return;
                }
                _error.postValue(null);
                _timelineResults.postValue(new TimelineResult(lowerbound, upperbound, result));
            }

            @Override
            public void onFailure(Throwable throwable) {
                if (requestId != activeRequestId.get()) {
                    return;
                }
                if (attemptNumber < MAX_RETRIES) {
                    long delayMs = BASE_BACKOFF_MS << attemptNumber;
                    LOGGER.warn("Timeline exposure request failed for [" + lowerbound + ", " + upperbound
                            + "] (attempt " + (attemptNumber + 1) + " of " + (MAX_RETRIES + 1)
                            + "), retrying in " + delayMs + " ms", throwable);
                    mainHandler.postDelayed(
                            () -> fetchWithRetry(lowerbound, upperbound, attemptNumber + 1, requestId),
                            delayMs
                    );
                    return;
                }
                LOGGER.error("Timeline exposure request failed after " + (MAX_RETRIES + 1)
                        + " attempts for [" + lowerbound + ", " + upperbound + "]", throwable);
                _error.postValue(throwable);
            }
        });
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        cancelPendingRequests();
    }
}