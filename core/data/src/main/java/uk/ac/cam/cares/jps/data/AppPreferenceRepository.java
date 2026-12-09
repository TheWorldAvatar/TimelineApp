package uk.ac.cam.cares.jps.data;

import static android.content.Context.MODE_PRIVATE;

import android.content.Context;
import android.content.SharedPreferences;

import org.apache.log4j.Logger;

import java.util.List;

import uk.ac.cam.cares.jps.login.LoginRepository;
import uk.ac.cam.cares.jps.login.User;
import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;
import uk.ac.cam.cares.jps.utils.Utils;

public class AppPreferenceRepository {
    private Context context;
    private LoginRepository loginRepository;
    private final Logger LOGGER = Logger.getLogger(AppPreferenceRepository.class);

    private final String KEY_UPLOAD_DURATION = "upload_duration";
    private final String KEY_AUTO_START_ENABLED = "autostart_enabled";
    private final String KEY_LOCATION_PERMISSION_PROMPTED = "location_permission_prompted";
    private final String KEY_TOOLTIPS_SKIP = "tooltip_skip";
    private final String KEY_EXPOSURE_DATASET = "exposure_dataset";
    private final String KEY_EXPOSURE_DATASET_TABLE_NAME = "exposure_dataset_table_name";
    private final String KEY_EXPOSURE_CALC_TYPE = "exposure_calc_type";
    private final String KEY_EXPOSURE_DISTANCE = "exposure_distance";
    private final String KEY_SELECTED_EXPOSURE_PRESETS = "selected_exposure_presets";
    private final String KEY_DISPLAY_DATASETS = "display_datasets";
    private final String KEY_USE_MOCK_LOCATION = "use_mock_location";

    public AppPreferenceRepository(LoginRepository loginRepository, Context applicationContext) {
        this.context = applicationContext;
        this.loginRepository = loginRepository;
    }

    private <T> void setFieldInSharedPref(String fieldKey, T val) {
        loginRepository.getUserInfo(new RepositoryCallback<>() {
            @Override
            public void onSuccess(User result) {
                SharedPreferences preferences = context.getSharedPreferences(
                        Utils.getHashedFileName(result.getName()),
                        MODE_PRIVATE);
                if (val instanceof Boolean) {
                    preferences.edit().putBoolean(fieldKey, (Boolean) val).apply();
                } else if (val instanceof String) {
                    preferences.edit().putString(fieldKey, (String) val).apply();
                } else {
                    LOGGER.error("No corresponding handler for the provided type of app preference. Preference not saved. Please edit the source code!");
                }

            }

            @Override
            public void onFailure(Throwable error) {
                LOGGER.error("Cannot fetch the user info, no preference is saved.");
            }
        });
    }

    private <T> void getFieldFromSharedPref(RepositoryCallback<T> callback, String fieldKey, Class<T> type) {
        loginRepository.getUserInfo(new RepositoryCallback<>() {
            @Override
            public void onSuccess(User result) {
                SharedPreferences preferences = context.getSharedPreferences(
                        Utils.getHashedFileName(result.getName()),
                        MODE_PRIVATE);
                if (type == Boolean.class || type == boolean.class) {
                    Boolean val = preferences.getBoolean(fieldKey, false);
                    callback.onSuccess(type.cast(val));
                } else if (type == String.class) {
                    String val = preferences.getString(fieldKey, "");
                    callback.onSuccess(type.cast(val));
                } else {
                    LOGGER.error("No corresponding handler for the provided type of app preference. Preference not saved. Please edit the source code!");
                }

            }

            @Override
            public void onFailure(Throwable error) {
                LOGGER.error("Unable to fetch user info, hence failed to fetch shared pref.");
                callback.onFailure(error);
            }
        });
    }

    public void getUploadDuration(RepositoryCallback<String> callback) {
        getFieldFromSharedPref(callback, KEY_UPLOAD_DURATION, String.class);
    }

    public void setUploadDuration(String duration) {
        setFieldInSharedPref(KEY_UPLOAD_DURATION, duration);
    }

    public void getAutoStart(RepositoryCallback<Boolean> callback) {
        getFieldFromSharedPref(callback, KEY_AUTO_START_ENABLED, Boolean.class);
    }

    public void setAutoStart(Boolean autoStart) {
        setFieldInSharedPref(KEY_AUTO_START_ENABLED, autoStart);
    }

    public void getUseMockLocation(RepositoryCallback<Boolean> callback) {
        getFieldFromSharedPref(callback, KEY_USE_MOCK_LOCATION, Boolean.class);
    }

    public void setUseMockLocation(Boolean useMockLocation) {
        setFieldInSharedPref(KEY_USE_MOCK_LOCATION, useMockLocation);
    }

    public void getLocationPermissionPrompted(RepositoryCallback<Boolean> callback) {
        getFieldFromSharedPref(callback, KEY_LOCATION_PERMISSION_PROMPTED, Boolean.class);
    }

    public void setLocationPermissionPrompted(Boolean locationPermissionPrompted) {
        setFieldInSharedPref(KEY_LOCATION_PERMISSION_PROMPTED, locationPermissionPrompted);
    }

    public void getTooltipSkipped(RepositoryCallback<Boolean> callback) {
        getFieldFromSharedPref(callback, KEY_TOOLTIPS_SKIP, Boolean.class);
    }

    public void setTooltipSkipped(Boolean tooltipSkipped) {
        setFieldInSharedPref(KEY_TOOLTIPS_SKIP, tooltipSkipped);
    }

    public void getExposureDataset(RepositoryCallback<String> callback) {
        getFieldFromSharedPref(callback, KEY_EXPOSURE_DATASET, String.class);
    }

    public void setExposureDataset(String value) {
        setFieldInSharedPref(KEY_EXPOSURE_DATASET, value);
    }

    // AppPreferenceRepository — mirror setExposureDataset/getExposureDataset exactly, new key
    public void setExposureDatasetTableName(String value) {
        setFieldInSharedPref(KEY_EXPOSURE_DATASET_TABLE_NAME, value);
    }

    public void getExposureDatasetTableName(RepositoryCallback<String> callback) {
        getFieldFromSharedPref(callback, KEY_EXPOSURE_DATASET_TABLE_NAME, String.class);
    }

    public void getExposureCalcType(RepositoryCallback<String> callback) {
        getFieldFromSharedPref(callback, KEY_EXPOSURE_CALC_TYPE, String.class);
    }

    public void setExposureCalcType(String value) {
        setFieldInSharedPref(KEY_EXPOSURE_CALC_TYPE, value);
    }

    public void getExposureDistance(RepositoryCallback<String> callback) {
        getFieldFromSharedPref(callback, KEY_EXPOSURE_DISTANCE, String.class);
    }

    public void setExposureDistance(String value) {
        setFieldInSharedPref(KEY_EXPOSURE_DISTANCE, value);
    }

    /** Datasets drawn on the map, saved as a comma separated list of slots (see ExposureDisplaySlots). */
    public void getDisplayDatasets(RepositoryCallback<String> callback) {
        getFieldFromSharedPref(callback, KEY_DISPLAY_DATASETS, String.class);
    }

    public void setDisplayDatasets(String serializedSlots) {
        setFieldInSharedPref(KEY_DISPLAY_DATASETS, serializedSlots);
    }

    public void getSelectedExposurePresetIds(RepositoryCallback<List<String>> callback) {
        getFieldFromSharedPref(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String raw) {
                List<String> ids = ExposureCalculationPreset.parseIds(raw);
                // Nothing saved yet (the settings page never saves an empty selection), so default to
                // all available calculations instead of none.
                if (ids.isEmpty()) {
                    ids = ExposureCalculationPreset.getAllPresetIds();
                }
                callback.onSuccess(ids);
            }

            @Override
            public void onFailure(Throwable error) {
                callback.onFailure(error);
            }
        }, KEY_SELECTED_EXPOSURE_PRESETS, String.class);
    }

    public void setSelectedExposurePresetIds(List<String> presetIds) {
        final String serialized = ExposureCalculationPreset.serializeIds(presetIds);
        final List<ExposureCalculationPreset> resolved = ExposureCalculationPreset.fromIds(presetIds);
        final ExposureCalculationPreset primary = resolved.isEmpty() ? null : resolved.get(0);

        loginRepository.getUserInfo(new RepositoryCallback<>() {
            @Override
            public void onSuccess(User result) {
                SharedPreferences preferences = context.getSharedPreferences(
                        Utils.getHashedFileName(result.getName()),
                        MODE_PRIVATE);
                SharedPreferences.Editor editor = preferences.edit()
                        .putString(KEY_SELECTED_EXPOSURE_PRESETS, serialized);
                if (primary != null) {
                    editor.putString(KEY_EXPOSURE_DATASET, primary.getDisplayName());
                    editor.putString(KEY_EXPOSURE_DATASET_TABLE_NAME, primary.getTableName());
                } else {
                    editor.putString(KEY_EXPOSURE_DATASET, "");
                    editor.putString(KEY_EXPOSURE_DATASET_TABLE_NAME, "");
                }
                editor.apply();
            }

            @Override
            public void onFailure(Throwable error) {
                LOGGER.error("Cannot fetch the user info, selected exposure presets not saved.");
            }
        });
    }
}