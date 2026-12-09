package uk.ac.cam.cares.jps.timeline.viewmodel;

import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import java.time.LocalDate;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import uk.ac.cam.cares.jps.data.ExposureCalculationAgentRepository;
import uk.ac.cam.cares.jps.data.TripAgentRepository;
import uk.ac.cam.cares.jps.sensor.data.SensorCollectionStateManagerRepository;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

@HiltViewModel
public class TripAgentViewModel extends ViewModel {
    public static final class TripCompletion {
        public final LocalDate date;
        public final long completedAtMs;

        public TripCompletion(LocalDate date, long completedAtMs) {
            this.date = date;
            this.completedAtMs = completedAtMs;
        }
    }

    public static final class CalculationCompletion {
        public final LocalDate date;
        public final boolean exposureUpdated;
        public final long completedAtMs;

        public CalculationCompletion(LocalDate date, boolean exposureUpdated, long completedAtMs) {
            this.date = date;
            this.exposureUpdated = exposureUpdated;
            this.completedAtMs = completedAtMs;
        }
    }

    private final TripAgentRepository tripAgentRepository;
    private final ExposureCalculationAgentRepository exposureCalculationAgentRepository;
    private final SensorCollectionStateManagerRepository sensorCollectionStateManagerRepository;
    private final MutableLiveData<Boolean> _isRunning = new MutableLiveData<>(false);
    private final MutableLiveData<Throwable> _error = new MutableLiveData<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final MutableLiveData<TripCompletion> _tripsCompleted = new MutableLiveData<>();
    private final MutableLiveData<CalculationCompletion> _calculationCompleted = new MutableLiveData<>();
    private LocalDate pendingFollowUpDate;
    public LiveData<Boolean> isRunning = _isRunning;
    public LiveData<Throwable> error = _error;
    public LiveData<TripCompletion> tripsCompleted = _tripsCompleted;
    public LiveData<CalculationCompletion> calculationCompleted = _calculationCompleted;

    @Inject
    public TripAgentViewModel(TripAgentRepository tripAgentRepository,
                              ExposureCalculationAgentRepository exposureCalculationAgentRepository,
                              SensorCollectionStateManagerRepository sensorCollectionStateManagerRepository) {
        this.tripAgentRepository = tripAgentRepository;
        this.exposureCalculationAgentRepository = exposureCalculationAgentRepository;
        this.sensorCollectionStateManagerRepository = sensorCollectionStateManagerRepository;
    }

    public void requestPostRecordingTripAgent(LocalDate date) {
        if (date == null) {
            return;
        }
        if (Boolean.TRUE.equals(_isRunning.getValue())) {
            pendingFollowUpDate = date;
            return;
        }
        runTripAgent(date);
    }

    public void runTripAgent(LocalDate date) {
        // a run is already in progress (manual button or the automatic timer): do not start another
        if (Boolean.TRUE.equals(_isRunning.getValue())) {
            return;
        }
        Long lowerbound = date != null ? TrajectoryViewModel.calculateLowerbound(date) : null;
        Long upperbound = date != null ? TrajectoryViewModel.calculateUpperbound(date) : null;
        _isRunning.setValue(true);

        sensorCollectionStateManagerRepository.getDeviceId(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String deviceId) {
                runTripAgentForDevice(deviceId, date, lowerbound, upperbound);
            }

            @Override
            public void onFailure(Throwable error) {
                _error.postValue(new Throwable("Could not retrieve deviceId", error));
                finishRun();
            }
        });
    }

    private void runTripAgentForDevice(String deviceId, LocalDate date, Long lowerbound, Long upperbound) {
        tripAgentRepository.runTripAgent(lowerbound, upperbound, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                _tripsCompleted.postValue(new TripCompletion(date, System.currentTimeMillis()));
                exposureCalculationAgentRepository.triggerCalculation(lowerbound, upperbound, new RepositoryCallback<>() {
                    @Override
                    public void onSuccess(String exposureResult) {
                        _calculationCompleted.postValue(
                                new CalculationCompletion(date, true, System.currentTimeMillis()));
                        _error.postValue(null);
                        finishRun();
                    }

                    @Override
                    public void onFailure(Throwable throwable) {
                        // Trajectory processing still succeeded even if exposure calculation failed
                        _calculationCompleted.postValue(
                                new CalculationCompletion(date, false, System.currentTimeMillis()));
                        _error.postValue(throwable);
                        finishRun();
                    }
                });
            }

            @Override
            public void onFailure(Throwable throwable) {
                _error.postValue(throwable);
                finishRun();
            }
        });
    }

    private void finishRun() {
        mainHandler.post(() -> {
            LocalDate nextDate = pendingFollowUpDate;
            pendingFollowUpDate = null;
            _isRunning.setValue(false);
            if (nextDate != null) {
                runTripAgent(nextDate);
            }
        });
    }
}