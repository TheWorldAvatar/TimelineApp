package uk.ac.cam.cares.jps.sensor.ui;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.ArrayList;
import java.util.List;

import uk.ac.cam.cares.jps.sensor.source.handler.SensorType;

public class RecordingState {
    private final MutableLiveData<Boolean> _isRecording = new MutableLiveData<>(false);

    private final MutableLiveData<Boolean> _hasAccountError = new MutableLiveData<>(false);

    private final MutableLiveData<List<SensorType>> _selectedSensors = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<Boolean> _allToggledOn = new MutableLiveData<>(false);
    private final MutableLiveData<Long> _recordingUploadCompletedAtMs = new MutableLiveData<>(null);

    public LiveData<Boolean> getIsRecording() {
        return _isRecording;
    }

    public LiveData<Boolean> getHasAccountError() {
        return _hasAccountError;
    }

    public LiveData<List<SensorType>> getSelectedSensors() {
        return _selectedSensors;
    }

    public LiveData<Boolean> getAllToggledOn() {
        return _allToggledOn;
    }

    public LiveData<Long> getRecordingUploadCompletedAtMs() {
        return _recordingUploadCompletedAtMs;
    }

    public void postIsRecording(Boolean isRecording) {
        _isRecording.postValue(isRecording);
    }

    public void setIsRecording(Boolean isRecording) {
        _isRecording.setValue(isRecording);
    }

    /** Call on the main thread once the error has been shown, so it is not replayed. */
    public void clearAccountError() {
        _hasAccountError.setValue(false);
    }

    public void postHasAccountError(Boolean hasAccountError) {
        _hasAccountError.postValue(hasAccountError);
    }

    public void postSelectedSensors(List<SensorType> selectedSensors) {
        _selectedSensors.postValue(selectedSensors);
    }

    public void setSelectedSensors(List<SensorType> selectedSensors) {
        _selectedSensors.setValue(selectedSensors);
    }

    public void setAllToggledOn(Boolean allToggledOn) {
        _allToggledOn.setValue(allToggledOn);
    }

    public void postRecordingUploadCompleted(long completedAtMs) {
        _recordingUploadCompletedAtMs.postValue(completedAtMs);
    }

    public void clearRecordingUploadCompleted() {
        _recordingUploadCompletedAtMs.setValue(null);
    }
}
