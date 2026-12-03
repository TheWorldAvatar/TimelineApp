package uk.ac.cam.cares.jps.network;

import android.content.Context;

import com.android.volley.DefaultRetryPolicy;
import com.android.volley.NetworkResponse;
import com.android.volley.Request;
import com.android.volley.RequestQueue;
import com.android.volley.Response;
import com.android.volley.VolleyError;
import com.android.volley.toolbox.StringRequest;

import org.apache.log4j.Logger;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import okhttp3.HttpUrl;
import uk.ac.cam.cares.jps.model.ExposureDataset;

public class ExposureFeatureInfoNetworkSource {
    private static final Logger LOGGER = Logger.getLogger(ExposureFeatureInfoNetworkSource.class);
    private final RequestQueue requestQueue;
    private final Context context;

    public ExposureFeatureInfoNetworkSource(RequestQueue requestQueue, Context context) {
        this.requestQueue = requestQueue;
        this.context = context;
    }

    public void getTimelineResults(String accessToken, long lowerbound, long upperbound,
                                   Response.Listener<String> onSuccess, Response.ErrorListener onFailure) {
        String uri = HttpUrl.get(context.getString(uk.ac.cam.cares.jps.utils.R.string.host_with_port)).newBuilder()
                .addPathSegments(context.getString(uk.ac.cam.cares.jps.utils.R.string.exposurefeatureinfoagent_timeline))
                .addQueryParameter("lowerbound", Instant.ofEpochMilli(lowerbound).toString())
                .addQueryParameter("upperbound", Instant.ofEpochMilli(upperbound).toString())
                .build().toString();
        LOGGER.info("Requesting exposure timeline results: " + uri);

        // describeError() puts the HTTP status and the start of the agent's reply into the exception message
        StringRequest request = new StringRequest(Request.Method.GET, uri, onSuccess,
                error -> onFailure.onErrorResponse(describeError(error))) {
            @Override
            public Map<String, String> getHeaders() {
                Map<String, String> headers = new HashMap<>();
                headers.put("Authorization", "Bearer " + accessToken);
                return headers;
            }
        };
        request.setShouldCache(false);
        // Was 10 s timeout with 2 automatic retries. The agent keeps working on a request after the app gives up
        // on it, so every retry started another full copy of the same heavy query set on the server (3 days at
        // a time x 3 attempts), which made the stack's SPARQL endpoints return errors. Now: one attempt, with a
        // 5 min timeout. Requests go straight to the origin server (see origin_ip / OkHttpStack in the utils
        // module), so Cloudflare's 100 s limit no longer applies. The callers decide whether and how to try again.
        request.setRetryPolicy(new DefaultRetryPolicy(TIMELINE_TIMEOUT_MS, 0, DefaultRetryPolicy.DEFAULT_BACKOFF_MULT));
        requestQueue.add(request);
    }

    private static final int TIMELINE_TIMEOUT_MS = 300_000;

    /** Adds "HTTP <status>: <start of body>" to the error so logs show why the agent failed. */
    private static VolleyError describeError(VolleyError error) {
        NetworkResponse response = error.networkResponse;
        if (response == null) {
            return error;   // timeout / no connection: Volley's own message says it
        }
        String body = response.data == null ? "" : new String(response.data, StandardCharsets.UTF_8);
        body = body.replaceAll("\\s+", " ").trim();
        if (body.length() > 200) {
            body = body.substring(0, 200) + "…";
        }
        return new VolleyError("HTTP " + response.statusCode + (body.isEmpty() ? "" : ": " + body), error);
    }

    /**
     * @param rdfType optional dcat:Dataset subtype IRI to filter by; pass null for the default
     *                (http://www.w3.org/ns/dcat#Dataset), matching ExposureFeatureInfoAgent's default.
     */
    public void getDatasets(String accessToken, String rdfType,
                            Response.Listener<List<ExposureDataset>> onSuccess,
                            Response.ErrorListener onFailure) {
        HttpUrl.Builder urlBuilder = HttpUrl.get(context.getString(uk.ac.cam.cares.jps.utils.R.string.host_with_port)).newBuilder()
                .addPathSegments(context.getString(uk.ac.cam.cares.jps.utils.R.string.exposurefeatureinfoagent_datasets));
        if (rdfType != null) {
            urlBuilder.addQueryParameter("rdf_type", rdfType);
        }
        String uri = urlBuilder.build().toString();

        StringRequest request = new StringRequest(Request.Method.GET, uri, s -> {
            try {
                JSONArray jsonArray = new JSONArray(s);
                List<ExposureDataset> datasets = new ArrayList<>();
                for (int i = 0; i < jsonArray.length(); i++) {
                    JSONObject dataset = jsonArray.getJSONObject(i);
                    String name = dataset.getString("name");
                    String iri = dataset.getString("iri");
                    datasets.add(new ExposureDataset(name, iri));
                }
                onSuccess.onResponse(datasets);
            } catch (JSONException e) {
                throw new RuntimeException(e);
            }
        }, onFailure) {
            @Override
            public Map<String, String> getHeaders() {
                Map<String, String> headers = new HashMap<>();
                headers.put("Authorization", "Bearer " + accessToken);
                return headers;
            }
        };
        request.setShouldCache(false);
        request.setRetryPolicy(new DefaultRetryPolicy(10000, 2, DefaultRetryPolicy.DEFAULT_BACKOFF_MULT));
        requestQueue.add(request);
    }
}