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
