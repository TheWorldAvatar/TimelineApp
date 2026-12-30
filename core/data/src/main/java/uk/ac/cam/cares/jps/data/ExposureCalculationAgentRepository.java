package uk.ac.cam.cares.jps.data;

import android.content.Context;

import java.util.List;
import java.util.function.Consumer;

import uk.ac.cam.cares.jps.login.LoginRepository;
import uk.ac.cam.cares.jps.model.ExposureDataset;
import uk.ac.cam.cares.jps.model.ExposureScheduleRequest;
import uk.ac.cam.cares.jps.network.ExposureCalculationAgentNetworkSource;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

public class ExposureCalculationAgentRepository {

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

    /**
     * Registers the automatic calculations one at a time, stopping at the first failure.
     * Registering the same settings again is harmless.
     */
    public void registerSchedules(List<ExposureScheduleRequest> requests, RepositoryCallback<Void> callback) {
        registerNext(requests, 0, callback);
    }

    private void registerNext(List<ExposureScheduleRequest> requests, int index,
                              RepositoryCallback<Void> callback) {
        if (index >= requests.size()) {
            callback.onSuccess(null);
            return;
        }
        ExposureScheduleRequest request = requests.get(index);
        Consumer<Throwable> failed = error -> callback.onFailure(new Exception(
                request.datasetName + " (" + ExposureDataset.shortName(request.calculationTypeIri) + ")", error));
        loginRepository.getAccessToken(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String token) {
                networkSource.registerSchedule(token, request.calculationTypeIri, request.distanceMeters,
                        request.datasetIri,
                        response -> registerNext(requests, index + 1, callback),
                        failed::accept);
            }

            @Override
            public void onFailure(Throwable error) {
                failed.accept(error);
            }
        });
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
}
