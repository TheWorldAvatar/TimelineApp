package uk.ac.cam.cares.jps.sensor.data;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.ContextCompat;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import org.apache.log4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import uk.ac.cam.cares.jps.data.AppPreferenceRepository;
import uk.ac.cam.cares.jps.sensor.SensorService;
import uk.ac.cam.cares.jps.sensor.source.database.SensorLocalSource;
import uk.ac.cam.cares.jps.sensor.source.handler.SensorHandlerManager;
import uk.ac.cam.cares.jps.sensor.source.handler.SensorType;
import uk.ac.cam.cares.jps.sensor.source.worker.SensorUploadWorker;
import uk.ac.cam.cares.jps.sensor.source.worker.UnsentDataUploadWorker;
import uk.ac.cam.cares.jps.sensor.ui.RecordingState;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

public class SensorRepository {
    private static final String UNIQUE_SENSOR_UPLOAD_WORK = "pending_sensor_upload";
    private static final String UNIQUE_UNSENT_UPLOAD_WORK = "pending_unsent_data_upload";

    SensorCollectionStateManagerRepository sensorCollectionStateManagerRepository;
    SensorLocalSource sensorLocalSource;
    AppPreferenceRepository appPreferenceRepository;
    SensorHandlerManager sensorHandlerManager;
    RecordingState recordingState;
    Logger LOGGER = Logger.getLogger(SensorRepository.class);
    Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private LiveData<WorkInfo> activeUploadLiveData;
    private Observer<WorkInfo> activeUploadObserver;

    public SensorRepository(Context applicationContext,
                            SensorCollectionStateManagerRepository sensorCollectionStateManagerRepository,
                            SensorLocalSource sensorLocalSource,
                            AppPreferenceRepository appPreferenceRepository,
                            SensorHandlerManager sensorHandlerManager,
                            RecordingState recordingState) {
        this.context = applicationContext;
        this.sensorCollectionStateManagerRepository = sensorCollectionStateManagerRepository;
        this.sensorLocalSource = sensorLocalSource;
        this.appPreferenceRepository = appPreferenceRepository;
        this.sensorHandlerManager = sensorHandlerManager;
        this.recordingState = recordingState;
        schedulePendingUploads();
    }

    private void schedulePendingUploads() {
        try {
            Constraints networkConstraints = new Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build();

            OneTimeWorkRequest sensorUpload = new OneTimeWorkRequest.Builder(SensorUploadWorker.class)
                    .addTag("dataUploadWork")
                    .setConstraints(networkConstraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build();

            OneTimeWorkRequest unsentUpload = new OneTimeWorkRequest.Builder(UnsentDataUploadWorker.class)
                    .addTag("unsentDataUploadWorker")
                    .setConstraints(networkConstraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build();

            WorkManager workManager = WorkManager.getInstance(context);
            workManager.enqueueUniqueWork(UNIQUE_SENSOR_UPLOAD_WORK, ExistingWorkPolicy.KEEP, sensorUpload);
            workManager.enqueueUniqueWork(UNIQUE_UNSENT_UPLOAD_WORK, ExistingWorkPolicy.KEEP, unsentUpload);
        } catch (IllegalStateException e) {
            LOGGER.warn("WorkManager not yet initialized when creating SensorRepository", e);
        }
    }

    public void startRecording(List<SensorType> selectedSensorTypes, RepositoryCallback<Boolean> callback) {
        LOGGER.info("start recording with selected sensors");
        mainHandler.post(() -> {
            if (activeUploadLiveData != null && activeUploadObserver != null) {
                activeUploadLiveData.removeObserver(activeUploadObserver);
                activeUploadLiveData = null;
                activeUploadObserver = null;
            }
            recordingState.clearRecordingUploadCompleted();
        });
        final List<SensorType> sensorsToRecord = selectedSensors(selectedSensorTypes);
        final String newSessionId = UUID.randomUUID().toString();

        sensorCollectionStateManagerRepository.getHashedFileName(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String hashedFileName) {
                sensorLocalSource.initAppDataBase(hashedFileName);
                LOGGER.info("successfully init local database");

                sensorCollectionStateManagerRepository.beginNewSession(newSessionId, sensorsToRecord, new RepositoryCallback<>() {
                    @Override
                    public void onSuccess(String deviceId) {
                        appPreferenceRepository.getUseMockLocation(new RepositoryCallback<>() {
                            @Override
                            public void onSuccess(Boolean useMockLocation) {
                                boolean enabled = Boolean.TRUE.equals(useMockLocation);
                                startSensorService(deviceId, newSessionId, sensorsToRecord, enabled, callback);
                            }

                            @Override
                            public void onFailure(Throwable error) {
                                LOGGER.warn("Failed to read mock location preference; defaulting to false", error);
                                startSensorService(deviceId, newSessionId, sensorsToRecord, false, callback);
                            }
                        });
                    }

                    @Override
                    public void onFailure(Throwable error) {
                        callback.onFailure(error);
                    }
                });
            }

            @Override
            public void onFailure(Throwable error) {
                callback.onFailure(error);
            }
        });
    }

    private void startSensorService(String deviceId,
                                    String sessionId,
                                    List<SensorType> sensorsToRecord,
                                    boolean useMockLocation,
                                    RepositoryCallback<Boolean> callback) {
        sensorHandlerManager.setUseMockLocation(useMockLocation);
        Intent intent = new Intent(context, SensorService.class);
        intent.putExtra("deviceId", deviceId);
        intent.putExtra("sessionId", sessionId);
        intent.putExtra("useMockLocation", useMockLocation);
        intent.putParcelableArrayListExtra("selectedSensors", new ArrayList<>(sensorsToRecord));
        ContextCompat.startForegroundService(context, intent);
        callback.onSuccess(true);
    }

    public void setUseMockLocation(boolean enabled) {
        sensorHandlerManager.setUseMockLocation(enabled);
    }

    public void watchPostRecordingUpload(UUID uploadWorkId) {
        if (uploadWorkId == null) {
            return;
        }
        mainHandler.post(() -> {
            if (activeUploadLiveData != null && activeUploadObserver != null) {
                activeUploadLiveData.removeObserver(activeUploadObserver);
            }
            LiveData<WorkInfo> liveData = WorkManager.getInstance(context).getWorkInfoByIdLiveData(uploadWorkId);
            Observer<WorkInfo> observer = new Observer<>() {
                @Override
                public void onChanged(WorkInfo workInfo) {
                    if (workInfo == null) {
                        return;
                    }
                    WorkInfo.State state = workInfo.getState();
                    if (state == WorkInfo.State.SUCCEEDED) {
                        liveData.removeObserver(this);
                        if (activeUploadLiveData == liveData) {
                            activeUploadLiveData = null;
                            activeUploadObserver = null;
                        }
                        recordingState.postRecordingUploadCompleted(System.currentTimeMillis());
                    } else if (state == WorkInfo.State.FAILED || state == WorkInfo.State.CANCELLED) {
                        liveData.removeObserver(this);
                        if (activeUploadLiveData == liveData) {
                            activeUploadLiveData = null;
                            activeUploadObserver = null;
                        }
                    }
                }
            };
            activeUploadLiveData = liveData;
            activeUploadObserver = observer;
            liveData.observeForever(observer);
        });
    }

    private List<SensorType> selectedSensors(List<SensorType> selectedSensorTypes) {
        return selectedSensorTypes != null ? selectedSensorTypes : new ArrayList<>();
    }

    public void stopRecording() {
        LOGGER.info("stop recording");
        sensorCollectionStateManagerRepository.clearRecordingSession();
        context.stopService(new Intent(context, SensorService.class));
    }

    public boolean isTaskRunning(String taskId) {
        if (taskId == null || taskId.isEmpty()) {
            return false;
        }
        return isServiceRunning(SensorService.class);
    }

    public boolean isServiceRunning(Class<?> serviceClass) {
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        for (ActivityManager.RunningServiceInfo service : manager.getRunningServices(Integer.MAX_VALUE)) {
            if (SensorService.class.getName().equals(service.service.getClassName())) {
                return true;
            }
        }
        return false;
    }
}