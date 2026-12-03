package uk.ac.cam.cares.jps.data;

import android.content.Context;

import uk.ac.cam.cares.jps.login.LoginRepository;
import uk.ac.cam.cares.jps.network.TripAgentNetworkSource;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

public class TripAgentRepository {
    private final TripAgentNetworkSource tripAgentNetworkSource;
    private final LoginRepository loginRepository;
    private final Context context;

    public TripAgentRepository(TripAgentNetworkSource tripAgentNetworkSource,
                               LoginRepository loginRepository,
                               Context context) {
        this.tripAgentNetworkSource = tripAgentNetworkSource;
        this.loginRepository = loginRepository;
        this.context = context;
    }

    public void runTripAgent(Long lowerbound, Long upperbound, RepositoryCallback<String> callback) {
        loginRepository.getAccessToken(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String accessToken) {
                tripAgentNetworkSource.processTrajectoryForTimeline(accessToken, lowerbound, upperbound,
                        // the agent answers 202 as soon as the job is queued; wait until it has actually finished
                        queuedResponse -> JobPoller.awaitCompletion(queuedResponse,
                                // A fresh token for EVERY poll. The job can run for minutes and the poll uses the same
                                // endpoint for up to 10 minutes, so the token captured when the job was queued can
                                // expire part-way through, after which every poll is a 401 and the wait is abandoned
                                // even though the job is still running (or already finished) on the server.
                                // getAccessToken refreshes the token only when it is about to expire.
                                fetchCallback -> loginRepository.getAccessToken(new RepositoryCallback<>() {
                                    @Override
                                    public void onSuccess(String freshToken) {
                                        tripAgentNetworkSource.getActiveJobs(freshToken,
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
                                        callback.onSuccess(queuedResponse);
                                    }

                                    @Override
                                    public void onFailure(Throwable error) {
                                        callback.onFailure(new Throwable("Failed while waiting for trip agent", error));
                                    }
                                }),
                        error -> callback.onFailure(new Throwable("Failed to run trip agent", error)));
            }

            @Override
            public void onFailure(Throwable error) {
                callback.onFailure(error);
            }
        });
    }
}