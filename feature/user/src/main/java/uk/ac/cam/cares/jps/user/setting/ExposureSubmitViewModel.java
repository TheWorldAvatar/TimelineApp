package uk.ac.cam.cares.jps.user.setting;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import uk.ac.cam.cares.jps.data.ExposureCalculationAgentRepository;
import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

/** Runs a submitted calculation. Activity scoped, so it carries on if the page is closed. */
@HiltViewModel
public class ExposureSubmitViewModel extends ViewModel {

    private final ExposureCalculationAgentRepository calculationRepository;
    private final MutableLiveData<Boolean> running = new MutableLiveData<>(false);
    private final MutableLiveData<String> status = new MutableLiveData<>("");

    @Inject
    public ExposureSubmitViewModel(ExposureCalculationAgentRepository calculationRepository) {
        this.calculationRepository = calculationRepository;
    }

    LiveData<Boolean> isRunning() {
        return running;
    }

    LiveData<String> getStatus() {
        return status;
    }

    void submit(LocalDate date, List<ExposureCalculationPreset> presets) {
        if (Boolean.TRUE.equals(running.getValue())) return;
        running.setValue(true);
        status.setValue("Calculating exposure for " + date + "…");

        ZoneId zone = ZoneId.systemDefault();
        long lowerbound = date.atStartOfDay(zone).toInstant().toEpochMilli();
        long upperbound = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1;

        // Register first, so automatic updates exist even if today's calculation fails
        calculationRepository.registerSchedules(presets, new RepositoryCallback<>() {
            @Override
            public void onSuccess(Void unused) {
                calculate(date, presets, lowerbound, upperbound, "");
            }

            @Override
            public void onFailure(Throwable error) {
                calculate(date, presets, lowerbound, upperbound,
                        "\nAutomatic updates could not be set up.");
            }
        });
    }

    private void calculate(LocalDate date, List<ExposureCalculationPreset> presets,
                           long lowerbound, long upperbound, String note) {
        calculationRepository.triggerCalculation(presets, lowerbound, upperbound, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                finish("Calculation finished for " + date + note);
            }

            @Override
            public void onFailure(Throwable error) {
                finish(error.getMessage() + note);
            }
        });
    }

    private void finish(String message) {
        status.postValue(message);
        running.postValue(false);
    }
}
