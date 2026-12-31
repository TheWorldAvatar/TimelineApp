package uk.ac.cam.cares.jps.user.setting;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import java.util.List;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import uk.ac.cam.cares.jps.data.ExposureCalculationAgentRepository;
import uk.ac.cam.cares.jps.model.ExposureScheduleRequest;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

/** Registers automatic calculations. Activity scoped, so it carries on if the page is closed. */
@HiltViewModel
public class ExposureSubmitViewModel extends ViewModel {

    private final ExposureCalculationAgentRepository calculationRepository;
    private final MutableLiveData<Boolean> running = new MutableLiveData<>(false);
    private final MutableLiveData<String> status = new MutableLiveData<>("");
    /** True after a successful save until the page has reacted to it. */
    private final MutableLiveData<Boolean> saved = new MutableLiveData<>(false);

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

    LiveData<Boolean> getSaved() {
        return saved;
    }

    void consumeSaved() {
        saved.setValue(false);
    }

    void submit(List<ExposureScheduleRequest> requests) {
        if (Boolean.TRUE.equals(running.getValue())) return;
        running.setValue(true);
        status.setValue("Saving…");

        calculationRepository.registerSchedules(requests, new RepositoryCallback<>() {
            @Override
            public void onSuccess(Void unused) {
                saved.postValue(true);
                finish("");
            }

            @Override
            public void onFailure(Throwable error) {
                finish("Could not turn on " + error.getMessage() + ". Others before it may be on; "
                        + "check Currently running, then try again.");
            }
        });
    }

    private void finish(String message) {
        status.postValue(message);
        running.postValue(false);
    }
}
