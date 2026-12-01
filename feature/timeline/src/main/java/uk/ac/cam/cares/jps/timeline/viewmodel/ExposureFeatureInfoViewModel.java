package uk.ac.cam.cares.jps.timeline.viewmodel;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import uk.ac.cam.cares.jps.data.ExposureFeatureInfoRepository;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

@HiltViewModel
public class ExposureFeatureInfoViewModel extends ViewModel {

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

    public void getTimelineResults(long lowerbound, long upperbound) {
        exposureFeatureInfoRepository.getTimelineResults(lowerbound, upperbound, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                _error.postValue(null);
                _timelineResults.postValue(new TimelineResult(lowerbound, upperbound, result));
            }

            @Override
            public void onFailure(Throwable throwable) {
                _error.postValue(throwable);
            }
        });
    }
}