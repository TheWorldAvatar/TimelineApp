package uk.ac.cam.cares.jps.ui.impl.viewmodel;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.apache.log4j.LogManager;
import org.apache.log4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import uk.ac.cam.cares.jps.data.AppPreferenceRepository;
import uk.ac.cam.cares.jps.data.ExposureDatasetRepository;
import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.model.ExposureDataset;
import uk.ac.cam.cares.jps.model.ExposureDisplaySlots;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

@HiltViewModel
public class AppPreferenceViewModel extends ViewModel {
    private final AppPreferenceRepository appPreferenceRepository;
    private final MutableLiveData<Boolean> _autoStart = new MutableLiveData<>(null);
    private final LiveData<Boolean> autoStart = _autoStart;

    private final MutableLiveData<String> _uploadDuration = new MutableLiveData<>("15 minutes");
    private final LiveData<String> uploadDuration = _uploadDuration;

    private final MutableLiveData<Boolean> _skipTooltips = new MutableLiveData<>(null);
    private final LiveData<Boolean> skipTooltips = _skipTooltips;

    private final MutableLiveData<Boolean> _locationPermissionPrompted = new MutableLiveData<>(null);
    private final LiveData<Boolean> locationPermissionPrompted = _locationPermissionPrompted;

    private final MutableLiveData<Boolean> _useMockLocation = new MutableLiveData<>(false);
    private final LiveData<Boolean> useMockLocation = _useMockLocation;

    private final MutableLiveData<String> _accountError = new MutableLiveData<>("");
    private final LiveData<String> accountError = _accountError;

    private final MutableLiveData<String> _exposureDataset = new MutableLiveData<>("");
    private final MutableLiveData<String> _exposureCalcType = new MutableLiveData<>("");
    private final MutableLiveData<String> _exposureDistance = new MutableLiveData<>("");
    private final MutableLiveData<String> _exposureDatasetTableName = new MutableLiveData<>("");
    private final MutableLiveData<List<String>> _selectedExposurePresetIds =
            new MutableLiveData<>(Collections.emptyList());

    /** Datasets drawn on the map: always ExposureDisplaySlots.MAX_SLOTS entries, "" = free slot. */
    private final MutableLiveData<List<String>> _displayDatasetSlots =
            new MutableLiveData<>(ExposureDisplaySlots.empty());

    private final ExposureDatasetRepository exposureDatasetRepository;

    private final MutableLiveData<List<ExposureDataset>> _availableDatasets =
            new MutableLiveData<>(Collections.emptyList());

    private final Logger LOGGER = LogManager.getLogger(AppPreferenceViewModel.class);

    @Inject
    public AppPreferenceViewModel(AppPreferenceRepository appPreferenceRepository,
                                  ExposureDatasetRepository exposureDatasetRepository) {
        this.appPreferenceRepository = appPreferenceRepository;
        this.exposureDatasetRepository = exposureDatasetRepository;
    }

    public void loadAllPreferences() {
        loadAutoStart();
        loadSkipTooltips();
        loadUploadDuration();
        loadLocationPermissionPrompted();
        loadUseMockLocation();
    }

    private void loadAutoStart() {
        RepositoryCallback<Boolean> callback = new RepositoryCallback<Boolean>() {
            @Override
            public void onSuccess(Boolean result) {
                _autoStart.postValue(result);
            }

            @Override
            public void onFailure(Throwable error) {
                _accountError.postValue("Account error.");
            }
        };
        appPreferenceRepository.getAutoStart(callback);
    }

    public void setAutoStart(Boolean val) {
        _autoStart.setValue(val);
        appPreferenceRepository.setAutoStart(_autoStart.getValue());
    }

    private void loadUploadDuration() {
        RepositoryCallback<String> callback = new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                _uploadDuration.postValue(result);
            }

            @Override
            public void onFailure(Throwable error) {
                _accountError.postValue("Account error.");
            }
        };
        appPreferenceRepository.getUploadDuration(callback);
    }

    public void setUploadDuration(String duration) {
        _uploadDuration.setValue(duration);
        appPreferenceRepository.setUploadDuration(duration);
    }

    private void loadSkipTooltips() {
        RepositoryCallback<Boolean> callback = new RepositoryCallback<>() {
            @Override
            public void onSuccess(Boolean result) {
                _skipTooltips.postValue(result);
            }

            @Override
            public void onFailure(Throwable error) {
                _accountError.postValue("Account error.");
            }
        };
        appPreferenceRepository.getTooltipSkipped(callback);
    }

    public void setSkipTooltips(Boolean skip) {
        _skipTooltips.setValue(skip);
        appPreferenceRepository.setTooltipSkipped(skip);
    }

    private void loadLocationPermissionPrompted() {
        RepositoryCallback<Boolean> callback = new RepositoryCallback<>() {
            @Override
            public void onSuccess(Boolean result) {
                _locationPermissionPrompted.postValue(true);
            }

            @Override
            public void onFailure(Throwable error) {
                _accountError.postValue("Account error.");
            }
        };
        appPreferenceRepository.getLocationPermissionPrompted(callback);
    }

    public void setLocationPermissionPrompted() {
        _locationPermissionPrompted.setValue(true);
        appPreferenceRepository.setLocationPermissionPrompted(true);
    }

    public void loadUseMockLocation() {
        appPreferenceRepository.getUseMockLocation(new RepositoryCallback<>() {
            @Override
            public void onSuccess(Boolean result) {
                _useMockLocation.postValue(Boolean.TRUE.equals(result));
            }

            @Override
            public void onFailure(Throwable error) {
                _accountError.postValue("Account error.");
            }
        });
    }

    public void setUseMockLocation(Boolean val) {
        boolean enabled = Boolean.TRUE.equals(val);
        _useMockLocation.setValue(enabled);
        appPreferenceRepository.setUseMockLocation(enabled);
    }

    public void setAccountError(String error) {
        _accountError.setValue(error);
    }

    public LiveData<Boolean> getAutoStart() {
        return autoStart;
    }

    public LiveData<String> getUploadDuration() {
        return uploadDuration;
    }

    public LiveData<Boolean> getSkipTooltips() {
        return skipTooltips;
    }

    public LiveData<Boolean> getLocationPermissionPrompted() {
        return locationPermissionPrompted;
    }

    public LiveData<Boolean> getUseMockLocation() {
        return useMockLocation;
    }

    public LiveData<String> getAccountError() {
        return accountError;
    }

    public void loadExposureParams() {
        appPreferenceRepository.getExposureDataset(new RepositoryCallback<>() {
            public void onSuccess(String result) { _exposureDataset.postValue(result); }
            public void onFailure(Throwable error) { _accountError.postValue("Account error."); }
        });
        appPreferenceRepository.getExposureDatasetTableName(new RepositoryCallback<>() {
            public void onSuccess(String result) { _exposureDatasetTableName.postValue(result); }
            public void onFailure(Throwable error) { _accountError.postValue("Account error."); }
        });
        appPreferenceRepository.getExposureCalcType(new RepositoryCallback<>() {
            public void onSuccess(String result) { _exposureCalcType.postValue(result); }
            public void onFailure(Throwable error) { _accountError.postValue("Account error."); }
        });
        appPreferenceRepository.getExposureDistance(new RepositoryCallback<>() {
            public void onSuccess(String result) { _exposureDistance.postValue(result); }
            public void onFailure(Throwable error) { _accountError.postValue("Account error."); }
        });
        appPreferenceRepository.getDisplayDatasets(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                _displayDatasetSlots.postValue(ExposureDisplaySlots.parse(result));
            }

            @Override
            public void onFailure(Throwable error) {
                _accountError.postValue("Account error.");
            }
        });
        appPreferenceRepository.getSelectedExposurePresetIds(new RepositoryCallback<>() {
            @Override
            public void onSuccess(List<String> result) {
                _selectedExposurePresetIds.postValue(result != null ? result : Collections.emptyList());
            }

            @Override
            public void onFailure(Throwable error) {
                _accountError.postValue("Account error.");
            }
        });
    }

    public void setSelectedExposurePresetIds(List<String> presetIds) {
        List<String> safeList = presetIds != null ? new ArrayList<>(presetIds) : Collections.emptyList();
        _selectedExposurePresetIds.setValue(safeList);
        appPreferenceRepository.setSelectedExposurePresetIds(safeList);

        List<ExposureCalculationPreset> resolved = ExposureCalculationPreset.fromIds(safeList);
        if (!resolved.isEmpty()) {
            ExposureCalculationPreset primary = resolved.get(0);
            _exposureDataset.setValue(primary.getDisplayName());
            _exposureDatasetTableName.setValue(primary.getTableName());
        } else {
            _exposureDataset.setValue("");
            _exposureDatasetTableName.setValue("");
        }
    }

    /** Sets which datasets are drawn on the map (one entry per slot) and saves the choice. */
    public void setDisplayDatasetSlots(List<String> slots) {
        List<String> clean = ExposureDisplaySlots.parse(String.join(",", slots));
        _displayDatasetSlots.setValue(clean);
        appPreferenceRepository.setDisplayDatasets(ExposureDisplaySlots.serialize(clean));
    }

    public LiveData<List<String>> getDisplayDatasetSlots() {
        return _displayDatasetSlots;
    }

    public LiveData<List<String>> getSelectedExposurePresetIds() {
        return _selectedExposurePresetIds;
    }

    public void setExposureDataset(String value) {
        _exposureDataset.setValue(value);
        appPreferenceRepository.setExposureDataset(value);
    }

    public void setExposureCalcType(String value) {
        _exposureCalcType.setValue(value);
        appPreferenceRepository.setExposureCalcType(value);
    }

    public void setExposureDistance(String value) {
        _exposureDistance.setValue(value);
        appPreferenceRepository.setExposureDistance(value);
    }

    public LiveData<String> getExposureDataset() { return _exposureDataset; }
    public LiveData<String> getExposureCalcType() { return _exposureCalcType; }
    public LiveData<String> getExposureDistance() { return _exposureDistance; }

    private final MutableLiveData<Boolean> _datasetsFailed = new MutableLiveData<>(false);

    /** True when the last attempt to load the datasets failed. */
    public LiveData<Boolean> getDatasetsFailed() {
        return _datasetsFailed;
    }

    public void loadAvailableDatasets() {
        _datasetsFailed.setValue(false);
        exposureDatasetRepository.getDatasets(new RepositoryCallback<>() {
            @Override
            public void onSuccess(List<ExposureDataset> result) {
                _availableDatasets.postValue(result);
            }

            @Override
            public void onFailure(Throwable error) {
                LOGGER.error("failed to load exposure datasets", error);
                _datasetsFailed.postValue(true);
            }
        });
    }

    public void setExposureDatasetTableName(String value) {
        _exposureDatasetTableName.setValue(value);
        appPreferenceRepository.setExposureDatasetTableName(value);
    }

    public LiveData<String> getExposureDatasetTableName() { return _exposureDatasetTableName; }

    public LiveData<List<ExposureDataset>> getAvailableDatasets() {
        return _availableDatasets;
    }
}