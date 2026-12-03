package uk.ac.cam.cares.jps.data;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import uk.ac.cam.cares.jps.login.LoginRepository;
import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.network.ExposureCalculationAgentNetworkSource;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

public class ExposureCalculationAgentRepository {

    private static final String DEFAULT_RDF_PREFIX = "https://www.theworldavatar.com/kg/ontoexposure/";

    private final ExposureCalculationAgentNetworkSource networkSource;
    private final AppPreferenceRepository appPreferenceRepository;
    private final LoginRepository loginRepository;
    private final Context context;

    private static final class CalculationTask {
        final String displayName;
        final String datasetIri;
        final String rdfType;
        final String distance;

        CalculationTask(String displayName, String datasetIri, String rdfType, String distance) {
            this.displayName = displayName;
            this.datasetIri = datasetIri;
            this.rdfType = rdfType;
            this.distance = distance;
        }
    }

    public ExposureCalculationAgentRepository(ExposureCalculationAgentNetworkSource networkSource,
                                              AppPreferenceRepository appPreferenceRepository,
                                              LoginRepository loginRepository,
                                              Context context) {
        this.networkSource = networkSource;
        this.appPreferenceRepository = appPreferenceRepository;
        this.loginRepository = loginRepository;
        this.context = context.getApplicationContext();
    }

    public void triggerCalculation(Long lowerbound, Long upperbound, RepositoryCallback<String> callback) {
        appPreferenceRepository.getSelectedExposurePresetIds(new RepositoryCallback<>() {
            @Override
            public void onSuccess(List<String> presetIds) {
                List<ExposureCalculationPreset> presets = ExposureCalculationPreset.fromIds(presetIds);
                runPresetTasks(presets, lowerbound, upperbound, callback);
            }

            @Override
            public void onFailure(Throwable error) {
                callback.onFailure(new Exception("Failed to load exposure calculation settings", error));
            }
        });
    }

    private void runPresetTasks(List<ExposureCalculationPreset> presets,
                                Long lowerbound,
                                Long upperbound,
                                RepositoryCallback<String> callback) {
        List<CalculationTask> tasks = new ArrayList<>();
        for (ExposureCalculationPreset preset : presets) {
            for (ExposureCalculationPreset.CalculationRequestSpec spec : preset.getRequests()) {
                String rdfType = DEFAULT_RDF_PREFIX + spec.getRdfTypeShortName();
                tasks.add(new CalculationTask(
                        preset.getDisplayName(),
                        preset.getDatasetIri(),
                        rdfType,
                        spec.getDistanceMeters()
                ));
            }
        }

        if (tasks.isEmpty()) {
            callback.onFailure(new IllegalStateException(
                    "No exposure calculation selected. Please select at least one option in Exposure Calculation Settings."));
            return;
        }

        runTaskAtIndex(tasks, 0, lowerbound, upperbound, "", callback);
    }

    /** Run checked preset requests sequentially so concurrent jobs do not overload the server. */
    private void runTaskAtIndex(List<CalculationTask> tasks,
                                int index,
                                Long lowerbound,
                                Long upperbound,
                                String lastResponse,
                                RepositoryCallback<String> callback) {
        if (index >= tasks.size()) {
            callback.onSuccess(lastResponse);
            return;
        }

        CalculationTask task = tasks.get(index);
        loginRepository.getAccessToken(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String accessToken) {
                networkSource.triggerCalculation(
                        accessToken,
                        task.rdfType,
                        task.distance,
                        task.datasetIri,
                        lowerbound,
                        upperbound,
                        queuedResponse -> awaitJob(queuedResponse, lowerbound, upperbound, new RepositoryCallback<>() {
                            @Override
                            public void onSuccess(String result) {
                                runTaskAtIndex(tasks, index + 1, lowerbound, upperbound, result, callback);
                            }

                            @Override
                            public void onFailure(Throwable error) {
                                callback.onFailure(new Exception(
                                        "Exposure calculation failed for " + task.displayName, error));
                            }
                        }),
                        error -> callback.onFailure(new Exception(
                                "Failed to trigger exposure calculation for " + task.displayName, error)));
            }

            @Override
            public void onFailure(Throwable error) {
                callback.onFailure(new Exception("Failed to fetch access token", error));
            }
        });
    }

    /** The agent answers 202 once the job is queued; report success only after the job has finished. */
    private void awaitJob(String queuedResponse,
                          Long lowerbound, Long upperbound,
                          RepositoryCallback<String> callback) {
        JobPoller.awaitCompletion(queuedResponse,
                // A fresh token for EVERY poll (see TripAgentRepository): the token captured when the job was
                // queued can expire while a long calculation is still running, turning every later poll into a
                // 401 and ending the wait early. getAccessToken only refreshes when the token is near expiry.
                fetchCallback -> loginRepository.getAccessToken(new RepositoryCallback<>() {
                    @Override
                    public void onSuccess(String freshToken) {
                        networkSource.getActiveJobs(freshToken,
                                fetchCallback::onSuccess,
                                e -> fetchCallback.onFailure(e));
                    }

                    @Override
                    public void onFailure(Throwable error) {
                        fetchCallback.onFailure(error);
                    }
                }),
                new RepositoryCallback<>() {
                    @Override
                    public void onSuccess(Void unused) {
                        invalidateCacheForRange(lowerbound, upperbound);
                        callback.onSuccess(queuedResponse);
                    }

                    @Override
                    public void onFailure(Throwable error) {
                        callback.onFailure(new Exception("Failed while waiting for exposure calculation", error));
                    }
                });
    }

    private void invalidateCacheForRange(Long lowerbound, Long upperbound) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate startDate = lowerbound != null
                ? Instant.ofEpochMilli(lowerbound).atZone(zone).toLocalDate()
                : LocalDate.now(zone);
        LocalDate endDate = (upperbound != null && upperbound > 0)
                ? Instant.ofEpochMilli(Math.max(lowerbound != null ? lowerbound : upperbound, upperbound - 1))
                .atZone(zone).toLocalDate()
                : startDate;

        SharedPreferences overviewPrefs = context.getSharedPreferences("exposure_overview_cache", Context.MODE_PRIVATE);
        SharedPreferences comparePrefs = context.getSharedPreferences("compare_trips_cache", Context.MODE_PRIVATE);
        SharedPreferences trajPrefs = context.getSharedPreferences("compare_trips_traj_cache", Context.MODE_PRIVATE);

        SharedPreferences.Editor overviewEd = overviewPrefs.edit();
        SharedPreferences.Editor compareEd = comparePrefs.edit();
        SharedPreferences.Editor trajEd = trajPrefs.edit();

        long now = System.currentTimeMillis();
        int guard = 0;
        for (LocalDate d = startDate; !d.isAfter(endDate) && guard < 31; d = d.plusDays(1), guard++) {
            String key = d.toString();
            overviewEd.remove(key);
            compareEd.remove(key);
            compareEd.putLong("__calc_ms|" + key, now);
            trajEd.remove("day|" + key);
        }

        overviewEd.putLong("__last_calc_ms", now).apply();
        compareEd.putLong("__last_calc_ms", now).apply();
        trajEd.apply();
    }
}