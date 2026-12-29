package uk.ac.cam.cares.jps.data;

import java.io.File;

import android.content.Context;

import uk.ac.cam.cares.jps.login.LoginRepository;
import uk.ac.cam.cares.jps.network.TrajectoryNetworkSource;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

/**
 * A repository class that gathers information for trajectory related requests and call the lower level network source.
 */
public class TrajectoryRepository {
    private TrajectoryNetworkSource trajectoryNetworkSource;
    private LoginRepository loginRepository;
    private Context context;

    /**
     * Constructor of the class. Instantiation of this class is done by dependency injection.
     * @param trajectoryNetworkSource Network source managed by this class, which is responsible for trajectory related request.
     * @param loginRepository Repository responsible for user login related functions.
     * @param context Context of the app.
     */
    public TrajectoryRepository(TrajectoryNetworkSource trajectoryNetworkSource,
                                LoginRepository loginRepository,
                                Context context) {
        this.trajectoryNetworkSource = trajectoryNetworkSource;
        this.loginRepository = loginRepository;
        this.context = context;
    }

    /**
     * Get trajectory of the logged in user on the chosen date
     * @param lowerbound lower bound of the chosen date in millisecond
     * @param upperbound upper bound of the chosen date in millisecond
     * @param callback Callback to notify UI level components when responses are returned from server
     */
    public void getTrajectory(
            long lowerbound,
            long upperbound,
            RepositoryCallback<String> callback
    ) {
        loginRepository.getAccessToken(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String accessToken) {
                trajectoryNetworkSource.getTrajectory(
                        accessToken,
                        lowerbound,
                        upperbound,
                        callback::onSuccess,
                        error -> callback.onFailure(
                                new Exception(
                                        "Failed to get trajectory for range ["
                                                + lowerbound + ", " + upperbound + "]",
                                        error
                                )
                        )
                );
            }

            @Override
            public void onFailure(Throwable error) {
                callback.onFailure(
                        new Exception("Failed to obtain access token", error)
                );
            }
        });
    }

    /** Deletes the history on the server, then every cached copy of it on the phone. */
    public void deleteHistory(RepositoryCallback<Void> callback) {
        loginRepository.getAccessToken(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String accessToken) {
                trajectoryNetworkSource.deleteHistory(accessToken, response -> {
                    clearCaches();
                    callback.onSuccess(null);
                }, callback::onFailure);
            }

            @Override
            public void onFailure(Throwable error) {
                callback.onFailure(error);
            }
        });
    }

    private void clearCaches() {
        for (String name : new String[]{"exposure_segment_cache", "exposure_overview_cache",
                "compare_trips_cache", "compare_trips_traj_cache", "weekly_trends_ui_state"}) {
            // commit(): must be on disk before the app restarts
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit();
        }
        File[] httpCache = new File(context.getCacheDir(), "volley").listFiles();
        if (httpCache != null) {
            for (File file : httpCache) {
                file.delete();
            }
        }
    }
}
