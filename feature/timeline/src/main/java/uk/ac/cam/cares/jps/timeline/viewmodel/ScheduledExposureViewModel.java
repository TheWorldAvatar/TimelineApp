package uk.ac.cam.cares.jps.timeline.viewmodel;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import uk.ac.cam.cares.jps.data.AppPreferenceRepository;
import uk.ac.cam.cares.jps.data.ExposureCalculationAgentRepository;
import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

/** Runs the automatic exposure calculation for the calculations ticked in the settings. */
@HiltViewModel
public class ScheduledExposureViewModel extends ViewModel {
    public static final class Completion {
        public final LocalDate date;
        public final long completedAtMs;

        Completion(LocalDate date) {
            this.date = date;
            this.completedAtMs = System.currentTimeMillis();
        }
    }

    private final ExposureCalculationAgentRepository calculationRepository;
    private final AppPreferenceRepository appPreferenceRepository;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final MutableLiveData<Completion> _completed = new MutableLiveData<>();
    private final MutableLiveData<Throwable> _error = new MutableLiveData<>();
    public final LiveData<Completion> completed = _completed;
    public final LiveData<Throwable> error = _error;

    @Inject
    public ScheduledExposureViewModel(ExposureCalculationAgentRepository calculationRepository,
                                      AppPreferenceRepository appPreferenceRepository) {
        this.calculationRepository = calculationRepository;
        this.appPreferenceRepository = appPreferenceRepository;
    }

    public void calculate(LocalDate date) {
        // never overlap with an earlier run that is still in progress
        if (date == null || !running.compareAndSet(false, true)) {
            return;
        }
        long lowerbound = TrajectoryViewModel.calculateLowerbound(date);
        long upperbound = TrajectoryViewModel.calculateUpperbound(date);

        appPreferenceRepository.getSelectedExposurePresetIds(new RepositoryCallback<>() {
            @Override
            public void onSuccess(List<String> ids) {
                calculationRepository.triggerCalculation(ExposureCalculationPreset.fromIds(ids),
                        lowerbound, upperbound, new RepositoryCallback<>() {
                            @Override
                            public void onSuccess(String result) {
                                _error.postValue(null);
                                finish(date);
                            }

                            @Override
                            public void onFailure(Throwable throwable) {
                                _error.postValue(throwable);
                                // earlier calculations in the list may have succeeded
                                finish(date);
                            }
                        });
            }

            @Override
            public void onFailure(Throwable throwable) {
                _error.postValue(throwable);
                running.set(false);
            }
        });
    }

    private void finish(LocalDate date) {
        running.set(false);
        _completed.postValue(new Completion(date));
    }
}
