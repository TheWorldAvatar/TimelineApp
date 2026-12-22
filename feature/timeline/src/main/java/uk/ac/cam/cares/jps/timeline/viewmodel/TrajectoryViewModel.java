package uk.ac.cam.cares.jps.timeline.viewmodel;

import android.util.Log;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.apache.log4j.Logger;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import uk.ac.cam.cares.jps.data.TrajectoryRepository;
import uk.ac.cam.cares.jps.timeline.model.trajectory.ActivityTrajectory;
import uk.ac.cam.cares.jps.timeline.model.trajectory.TrajectoryByDate;
import uk.ac.cam.cares.jps.timeline.model.trajectory.TrajectorySegment;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

@HiltViewModel
public class TrajectoryViewModel extends ViewModel implements SegmentClickInterface {
    private final TrajectoryRepository trajectoryRepository;
    private final MutableLiveData<TrajectoryByDate> _trajectory = new MutableLiveData<>();
    private final MutableLiveData<Throwable> _trajectoryError = new MutableLiveData<>();
    private final MutableLiveData<Boolean> _isFetchingTrajectory = new MutableLiveData<>();
    private final MutableLiveData<TrajectorySegment> _clickedSegment = new MutableLiveData<>(null);

    public LiveData<TrajectoryByDate> trajectory = _trajectory;
    public LiveData<Throwable> trajectoryError = _trajectoryError;
    public LiveData<Boolean> isFetchingTrajectory = _isFetchingTrajectory;
    public LiveData<TrajectorySegment> clickedSegment = _clickedSegment;

    private final MutableLiveData<ActivityTrajectory> _activityTrajectory = new MutableLiveData<>();
    private final MutableLiveData<Throwable> _activityTrajectoryError = new MutableLiveData<>();
    public LiveData<ActivityTrajectory> activityTrajectory = _activityTrajectory;
    public LiveData<Throwable> activityTrajectoryError = _activityTrajectoryError;

    private static final Logger LOGGER = Logger.getLogger(String.valueOf(TrajectoryViewModel.class));

    /** Identifies the newest trajectory request; replies to older ones are ignored. */
    private int latestRequest;
    private LocalDate inFlightActivityDate;
    private ActivityTrajectory cachedActivityTrajectory;

    @Inject
    public TrajectoryViewModel(TrajectoryRepository routeRepository) {
        this.trajectoryRepository = routeRepository;
    }

    /** Clears cached activity data for the date and re-fetches the latest trajectory from the server. */
    public void refreshTrajectory(LocalDate date) {
        if (date == null) return;
        synchronized (this) {
            if (cachedActivityTrajectory != null && date.equals(cachedActivityTrajectory.getDate())) {
                cachedActivityTrajectory = null;
            }
            if (date.equals(inFlightActivityDate)) {
                inFlightActivityDate = null;
            }
        }
        getTrajectory(date);
    }

    /** Loads the activity-split trajectory used for activity colouring and segment activity labels. */
    public void getActivityTrajectory(LocalDate date) {
        if (date == null) return;
        synchronized (this) {
            if (cachedActivityTrajectory != null && date.equals(cachedActivityTrajectory.getDate())) {
                _activityTrajectoryError.postValue(null);
                _activityTrajectory.postValue(cachedActivityTrajectory);
                enrichCurrentTrajectoryIfMatching(date, cachedActivityTrajectory.getGeojson());
                return;
            }
            if (date.equals(inFlightActivityDate)) {
                return;
            }
            inFlightActivityDate = date;
        }

        long lowerbound = calculateLowerbound(date);
        long upperbound = calculateUpperbound(date);

        trajectoryRepository.getActivityTrajectory(lowerbound, upperbound, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                ActivityTrajectory loaded = new ActivityTrajectory(date, result);
                synchronized (TrajectoryViewModel.this) {
                    if (date.equals(inFlightActivityDate)) {
                        inFlightActivityDate = null;
                    }
                    cachedActivityTrajectory = loaded;
                }
                _activityTrajectoryError.postValue(null);
                _activityTrajectory.postValue(loaded);
                enrichCurrentTrajectoryIfMatching(date, result);
            }

            @Override
            public void onFailure(Throwable error) {
                synchronized (TrajectoryViewModel.this) {
                    if (date.equals(inFlightActivityDate)) {
                        inFlightActivityDate = null;
                    }
                }
                LOGGER.error("Failed to get activity trajectory", error);
                _activityTrajectoryError.postValue(error);
            }
        });
    }

    public void getTrajectory(LocalDate date) {
        final int request = ++latestRequest;
        _trajectoryError.setValue(null);
        _isFetchingTrajectory.setValue(true);

        long lowerbound = calculateLowerbound(date);
        long upperbound = calculateUpperbound(date);

        trajectoryRepository.getTrajectory(lowerbound, upperbound, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                if (request != latestRequest) return;
                TrajectoryByDate trajectoryByDate = new TrajectoryByDate(result, date);
                ActivityTrajectory cached;
                synchronized (TrajectoryViewModel.this) {
                    cached = cachedActivityTrajectory;
                }
                if (cached != null && date.equals(cached.getDate())) {
                    trajectoryByDate = trajectoryByDate.withEnrichedActivities(cached.getGeojson());
                }
                _trajectory.postValue(trajectoryByDate);
                _isFetchingTrajectory.postValue(false);
                _trajectoryError.postValue(null);

                if (trajectoryByDate.hasUnknownActivity()) {
                    getActivityTrajectory(date);
                }
            }

            @Override
            public void onFailure(Throwable error) {
                if (request != latestRequest) {
                    LOGGER.warn("Ignoring failure of a superseded trajectory request", error);
                    return;
                }
                _trajectoryError.postValue(error);
                _isFetchingTrajectory.postValue(false);
            }
        });
    }

    private void enrichCurrentTrajectoryIfMatching(LocalDate date, String activityGeojson) {
        TrajectoryByDate current = _trajectory.getValue();
        if (current == null || !date.equals(current.getDate())) {
            return;
        }
        TrajectoryByDate enriched = current.withEnrichedActivities(activityGeojson);
        if (enriched == current) {
            return;
        }
        _trajectory.postValue(enriched);

        TrajectorySegment selected = _clickedSegment.getValue();
        if (selected != null) {
            for (TrajectorySegment seg : enriched.getTrajectorySegments()) {
                if (seg.getId() == selected.getId() && seg.getSessionId().equals(selected.getSessionId())) {
                    _clickedSegment.postValue(seg);
                    break;
                }
            }
        }
    }

    @Override
    public void setClickedSegment(Integer segmentId, String sessionId) {
        if (segmentId == null || sessionId == null) {
            _clickedSegment.postValue(null);
            Log.d("invalid click", "No point clicked or not on a segment.");
            return;
        }
        List<TrajectorySegment> trajectorySegments = Objects.requireNonNull(trajectory.getValue()).getTrajectorySegments();
        if (trajectorySegments.isEmpty()) {
            _clickedSegment.postValue(null);
            return;
        }
        for (TrajectorySegment segment : trajectorySegments) {
            if (segment.getId() == segmentId && segment.getSessionId().equals(sessionId)) {
                _clickedSegment.postValue(segment);
                return;
            }
        }
    }

    public void clearTrajectoryError() {
        _trajectoryError.setValue(null);
    }

    public void removeAllClicked() {
        _clickedSegment.postValue(null);
    }

    public static long calculateLowerbound(LocalDate date) {
        ZonedDateTime startOfDay = date.atStartOfDay(ZoneId.systemDefault());
        return startOfDay.toInstant().toEpochMilli();
    }

    public static long calculateUpperbound(LocalDate date) {
        ZonedDateTime endOfDay = date.atTime(23, 59, 59, 999999999)
                .atZone(ZoneId.systemDefault());
        return endOfDay.toInstant().toEpochMilli();
    }

    //todo: should use the phone's time zone instead of UTC
    private String convertDateFormat(LocalDate date) {
        ZonedDateTime convertedDateStart = date.atStartOfDay(ZoneId.systemDefault())
                .withZoneSameInstant(ZoneId.of("UTC"));
        return convertedDateStart.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSx"));
    }

    public void setFetching(boolean isFetching) {
        _isFetchingTrajectory.postValue(isFetching);
    }
}