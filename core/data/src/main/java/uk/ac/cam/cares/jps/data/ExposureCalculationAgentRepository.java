package uk.ac.cam.cares.jps.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Pair;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import uk.ac.cam.cares.jps.login.LoginRepository;
import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.network.ExposureCalculationAgentNetworkSource;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

public class ExposureCalculationAgentRepository {

    private static final String DEFAULT_RDF_PREFIX = "https://www.theworldavatar.com/kg/ontoexposure/";
    private final ExposureCalculationAgentNetworkSource networkSource;
    private final ExposureFeatureInfoRepository featureInfoRepository;
    private final LoginRepository loginRepository;
    private final Context context;

    public ExposureCalculationAgentRepository(ExposureCalculationAgentNetworkSource networkSource,
                                              ExposureFeatureInfoRepository featureInfoRepository,
                                              LoginRepository loginRepository,
                                              Context context) {
        this.networkSource = networkSource;
        this.featureInfoRepository = featureInfoRepository;
        this.loginRepository = loginRepository;
        this.context = context.getApplicationContext();
    }

    /** Runs every calculation of the given datasets one at a time, so the server is not overloaded. */
    public void triggerCalculation(List<ExposureCalculationPreset> presets, Long lowerbound, Long upperbound,
                                   RepositoryCallback<String> callback) {
        List<Pair<ExposureCalculationPreset, ExposureCalculationPreset.CalculationRequestSpec>> tasks =
                new ArrayList<>();
        for (ExposureCalculationPreset preset : presets) {
            for (ExposureCalculationPreset.CalculationRequestSpec spec : preset.getRequests()) {
                tasks.add(new Pair<>(preset, spec));
            }
        }
        if (tasks.isEmpty()) {
            callback.onFailure(new IllegalStateException("No exposure calculation selected"));
            return;
        }
        runTask(tasks, 0, lowerbound, upperbound, "", callback);
    }

    private void runTask(List<Pair<ExposureCalculationPreset, ExposureCalculationPreset.CalculationRequestSpec>> tasks,
                         int index, Long lowerbound, Long upperbound, String lastResponse,
                         RepositoryCallback<String> callback) {
        if (index >= tasks.size()) {
            callback.onSuccess(lastResponse);
            return;
        }
        ExposureCalculationPreset preset = tasks.get(index).first;
        ExposureCalculationPreset.CalculationRequestSpec spec = tasks.get(index).second;
        RepositoryCallback<String> next = new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                runTask(tasks, index + 1, lowerbound, upperbound, result, callback);
            }

            @Override
            public void onFailure(Throwable error) {
                callback.onFailure(new Exception("Calculation failed for " + preset.getDisplayName(), error));
            }
        };
        loginRepository.getAccessToken(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String accessToken) {
                networkSource.triggerCalculation(accessToken,
                        DEFAULT_RDF_PREFIX + spec.getRdfTypeShortName(), spec.getDistanceMeters(),
                        preset.getDatasetIri(), lowerbound, upperbound,
                        queuedResponse -> awaitJob(queuedResponse, lowerbound, upperbound, next),
                        next::onFailure);
            }

            @Override
            public void onFailure(Throwable error) {
                next.onFailure(error);
            }
        });
    }

    /**
     * Registers an automatic calculation for every request of the given datasets, one at a time.
     * Registering the same settings again is harmless.
     */
    public void registerSchedules(List<ExposureCalculationPreset> presets, RepositoryCallback<Void> callback) {
        List<Pair<ExposureCalculationPreset, ExposureCalculationPreset.CalculationRequestSpec>> tasks =
                new ArrayList<>();
        for (ExposureCalculationPreset preset : presets) {
            for (ExposureCalculationPreset.CalculationRequestSpec spec : preset.getRequests()) {
                tasks.add(new Pair<>(preset, spec));
            }
        }
        registerNext(tasks, 0, callback);
    }

    private void registerNext(List<Pair<ExposureCalculationPreset, ExposureCalculationPreset.CalculationRequestSpec>> tasks,
                              int index, RepositoryCallback<Void> callback) {
        if (index >= tasks.size()) {
            callback.onSuccess(null);
            return;
        }
        ExposureCalculationPreset preset = tasks.get(index).first;
        ExposureCalculationPreset.CalculationRequestSpec spec = tasks.get(index).second;
        withToken(callback, token -> networkSource.registerSchedule(token,
                DEFAULT_RDF_PREFIX + spec.getRdfTypeShortName(),
                Double.parseDouble(spec.getDistanceMeters()),
                preset.getDatasetIri(),
                response -> registerNext(tasks, index + 1, callback),
                callback::onFailure));
    }

    /** @param callback receives the agent's JSON array of schedules */
    public void getSchedules(RepositoryCallback<String> callback) {
        withToken(callback, token -> networkSource.getSchedules(token, callback::onSuccess, callback::onFailure));
    }

    /** Removes a schedule. The agent also deletes the matching results, so cached copies are dropped. */
    public void deleteSchedule(String id, RepositoryCallback<String> callback) {
        withToken(callback, token -> networkSource.deleteSchedule(token, id, response -> {
            featureInfoRepository.clearAll();
            for (String name : new String[]{"exposure_overview_cache", "compare_trips_cache"}) {
                context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
                        .clear()
                        .putLong("__last_calc_ms", System.currentTimeMillis())
                        .apply();
            }
            callback.onSuccess(response);
        }, callback::onFailure));
    }

    private <T> void withToken(RepositoryCallback<T> callback, Consumer<String> action) {
        loginRepository.getAccessToken(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String accessToken) {
                action.accept(accessToken);
            }

            @Override
            public void onFailure(Throwable error) {
                callback.onFailure(error);
            }
        });
    }

    /** The agent answers 202 once the job is queued; report success only after the job has finished. */
    private void awaitJob(String queuedResponse,
                          Long lowerbound, Long upperbound,
                          RepositoryCallback<String> callback) {
        JobPoller.awaitCompletion(queuedResponse,
                // A fresh token for EVERY poll: the token captured when the job was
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
        // the timeline's trip bubbles keep their own cache of results
        featureInfoRepository.clearAll();
    }
}