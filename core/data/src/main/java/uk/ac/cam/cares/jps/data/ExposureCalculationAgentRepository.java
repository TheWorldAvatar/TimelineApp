package uk.ac.cam.cares.jps.data;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import uk.ac.cam.cares.jps.login.LoginRepository;
import uk.ac.cam.cares.jps.network.ExposureCalculationAgentNetworkSource;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

public class ExposureCalculationAgentRepository {

    private static final String DEFAULT_RDF_PREFIX = "https://www.theworldavatar.com/kg/ontoexposure/";
    // Used only when the user has not saved a value in Exposure Calculation Settings yet
    private static final String DEFAULT_RDF_TYPE = "TrajectoryCount";
    private static final String DEFAULT_DISTANCE = "400";
    private static final String DEFAULT_EXPOSURE_DATASET_IRI = "https://theworldavatar.io/kg/952db046-2282-4af1-a351-be715b6d8c95"; // Hawker Centre

    private final ExposureCalculationAgentNetworkSource networkSource;
    private final AppPreferenceRepository appPreferenceRepository;
    private final LoginRepository loginRepository;
    private final Context context;

    public ExposureCalculationAgentRepository(ExposureCalculationAgentNetworkSource networkSource,
                                              AppPreferenceRepository appPreferenceRepository,
                                              LoginRepository loginRepository,
                                              Context context) {
        this.networkSource = networkSource;
        this.appPreferenceRepository = appPreferenceRepository;
        this.loginRepository = loginRepository;
        this.context = context.getApplicationContext();
    }

    /**
     * Runs ONE calculation using the dataset, calculation type and distance the user entered in
     * Exposure Calculation Settings. Anything not set yet falls back to the defaults above.
     */
    public void triggerCalculation(Long lowerbound, Long upperbound, RepositoryCallback<String> callback) {
        loginRepository.getAccessToken(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String accessToken) {
                appPreferenceRepository.getExposureDataset(new RepositoryCallback<>() {
                    @Override
                    public void onSuccess(String datasetPref) {
                        // The checklist version stored a display name (not an IRI) in this preference,
                        // so anything that is not an IRI is ignored and the default is used instead.
                        String datasetIri = (datasetPref == null || !datasetPref.startsWith("http"))
                                ? DEFAULT_EXPOSURE_DATASET_IRI : datasetPref;

                        appPreferenceRepository.getExposureCalcType(new RepositoryCallback<>() {
                            @Override
                            public void onSuccess(String calcTypePref) {
                                String rdfType = DEFAULT_RDF_PREFIX
                                        + ((calcTypePref == null || calcTypePref.isEmpty()) ? DEFAULT_RDF_TYPE : calcTypePref);

                                appPreferenceRepository.getExposureDistance(new RepositoryCallback<>() {
                                    @Override
                                    public void onSuccess(String distancePref) {
                                        String distance = (distancePref == null || distancePref.isEmpty())
                                                ? DEFAULT_DISTANCE : distancePref;
                                        run(accessToken, rdfType, distance, datasetIri, lowerbound, upperbound, callback);
                                    }

                                    @Override
                                    public void onFailure(Throwable error) {
                                        run(accessToken, rdfType, DEFAULT_DISTANCE, datasetIri, lowerbound, upperbound, callback);
                                    }
                                });
                            }

                            @Override
                            public void onFailure(Throwable error) {
                                callback.onFailure(new Exception("Failed to load exposure calc type setting", error));
                            }
                        });
                    }

                    @Override
                    public void onFailure(Throwable error) {
                        callback.onFailure(new Exception("Failed to load exposure dataset setting", error));
                    }
                });
            }

            @Override
            public void onFailure(Throwable error) {
                callback.onFailure(new Exception("Failed to fetch access token", error));
            }
        });
    }

    private void run(String accessToken, String rdfType, String distance, String datasetIri,
                     Long lowerbound, Long upperbound, RepositoryCallback<String> callback) {
        networkSource.triggerCalculation(accessToken, rdfType, distance, datasetIri, lowerbound, upperbound,
                queuedResponse -> awaitJob(queuedResponse, lowerbound, upperbound, callback),
                error -> callback.onFailure(new Exception("Failed to trigger exposure calculation", error)));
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