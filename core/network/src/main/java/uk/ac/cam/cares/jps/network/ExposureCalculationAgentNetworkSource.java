package uk.ac.cam.cares.jps.network;

import android.content.Context;

import com.android.volley.DefaultRetryPolicy;
import com.android.volley.Request;
import com.android.volley.RequestQueue;
import com.android.volley.Response;
import com.android.volley.VolleyError;
import com.android.volley.toolbox.StringRequest;

import org.apache.log4j.Logger;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import okhttp3.HttpUrl;

public class ExposureCalculationAgentNetworkSource {

    private static final Logger LOGGER = Logger.getLogger(ExposureCalculationAgentNetworkSource.class);
    private final RequestQueue requestQueue;
    private final Context context;

    public ExposureCalculationAgentNetworkSource(RequestQueue requestQueue, Context context) {
        this.requestQueue = requestQueue;
        this.context = context;
    }

    /**
     * @param accessToken bearer token for exposure-calculation-agent
     * @param rdfType     IRI of the calculation type, e.g. .../ontoexposure/TrajectoryCount
     * @param distance    buffer distance in metres
     * @param datasetIri  IRI of the exposure dataset (from ExposureFeatureInfoAgent's dataset list)
     */
    public void triggerCalculation(String accessToken, String rdfType, String distance, String datasetIri,
                                    Long lowerbound, Long upperbound,
                                    Response.Listener<String> onSuccess, Response.ErrorListener onFailure) {
        HttpUrl.Builder urlBuilder = HttpUrl.get(context.getString(uk.ac.cam.cares.jps.utils.R.string.host_with_port)).newBuilder()
                .addPathSegments(context.getString(uk.ac.cam.cares.jps.utils.R.string.exposurecalculationagent_triggerCalculation))
                .addQueryParameter("rdf_type", rdfType)
                .addQueryParameter("distance", distance)
                .addQueryParameter("dataset_iri", datasetIri);

        if (lowerbound != null) {
            urlBuilder.addQueryParameter("lowerbound", Instant.ofEpochMilli(lowerbound).toString());
        }
        if (upperbound != null) {
            urlBuilder.addQueryParameter("upperbound", Instant.ofEpochMilli(upperbound).toString());
        }

        String uri = urlBuilder.build().toString();
        LOGGER.info("Triggering exposure-calculation-agent: " + uri);

        StringRequest request = new StringRequest(Request.Method.POST, uri, onSuccess, error -> {
            LOGGER.error("exposure-calculation-agent call failed", error);
            onFailure.onErrorResponse(error);
        }) {
            @Override
            public Map<String, String> getHeaders() {
                Map<String, String> headers = new HashMap<>();
                headers.put("Authorization", "Bearer " + accessToken);
                return headers;
            }
        };
        request.setRetryPolicy(new DefaultRetryPolicy(1000000, 2, DefaultRetryPolicy.DEFAULT_BACKOFF_MULT));
        requestQueue.add(request);
    }

    /**
     * Fetch the authenticated user's queued and running jobs (JSON array). Finished jobs are not listed.
     */
    public void getActiveJobs(String accessToken, Response.Listener<String> onSuccess, Response.ErrorListener onFailure) {
        String uri = HttpUrl.get(context.getString(uk.ac.cam.cares.jps.utils.R.string.host_with_port)).newBuilder()
                .addPathSegments(context.getString(uk.ac.cam.cares.jps.utils.R.string.exposurecalculationagent_jobs_active))
                .build().toString();

        StringRequest request = new StringRequest(Request.Method.GET, uri, onSuccess, onFailure) {
            @Override
            public Map<String, String> getHeaders() {
                Map<String, String> headers = new HashMap<>();
                headers.put("Authorization", "Bearer " + accessToken);
                return headers;
            }
        };
        request.setRetryPolicy(new DefaultRetryPolicy(15000, 1, DefaultRetryPolicy.DEFAULT_BACKOFF_MULT));
        requestQueue.add(request);
    }

    // Paths are kept here so an existing local network_config.xml does not need new entries
    private static final String SCHEDULES_PATH = "exposure-calculation-agent/timeline/schedules";

    /** Registers a schedule; the agent returns the existing ID if the settings are already registered. */
    public void registerSchedule(String accessToken, String rdfType, double distance, String datasetIri,
                                 Response.Listener<String> onSuccess, Response.ErrorListener onFailure) {
        String body;
        try {
            body = new JSONObject()
                    .put("rdf_type", rdfType)
                    .put("dataset_iri", datasetIri)
                    .put("distance", distance)
                    .put("dataset_filter", new JSONObject())
                    .toString();
        } catch (JSONException e) {
            onFailure.onErrorResponse(new VolleyError("Invalid schedule settings", e));
            return;
        }
        sendScheduleRequest(Request.Method.POST, null, accessToken, body, onSuccess, onFailure);
    }

    public void getSchedules(String accessToken,
                             Response.Listener<String> onSuccess, Response.ErrorListener onFailure) {
        sendScheduleRequest(Request.Method.GET, null, accessToken, null, onSuccess, onFailure);
    }

    public void deleteSchedule(String accessToken, String id,
                               Response.Listener<String> onSuccess, Response.ErrorListener onFailure) {
        sendScheduleRequest(Request.Method.DELETE, id, accessToken, null, onSuccess, onFailure);
    }

    private void sendScheduleRequest(int method, String id, String accessToken, String body,
                                     Response.Listener<String> onSuccess, Response.ErrorListener onFailure) {
        HttpUrl.Builder url = HttpUrl.get(context.getString(uk.ac.cam.cares.jps.utils.R.string.host_with_port))
                .newBuilder()
                .addPathSegments(SCHEDULES_PATH);
        if (id != null) {
            url.addPathSegment(id);
        }
        StringRequest request = new StringRequest(method, url.build().toString(), onSuccess, onFailure) {
            @Override
            public Map<String, String> getHeaders() {
                Map<String, String> headers = new HashMap<>();
                headers.put("Authorization", "Bearer " + accessToken);
                return headers;
            }

            @Override
            public byte[] getBody() {
                return body == null ? null : body.getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public String getBodyContentType() {
                return "application/json; charset=utf-8";
            }
        };
        request.setShouldCache(false);
        request.setRetryPolicy(new DefaultRetryPolicy(30000, 0, DefaultRetryPolicy.DEFAULT_BACKOFF_MULT));
        requestQueue.add(request);
    }
}
