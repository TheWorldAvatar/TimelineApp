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

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import okhttp3.HttpUrl;

/**
 * Network source for constructing, sending and processing trajectory related requests to server
 */
public class TrajectoryNetworkSource {

    private static final Logger LOGGER = Logger.getLogger(TrajectoryNetworkSource.class);
    private final RequestQueue requestQueue;
    private final Context context;

    /**
     * Constructor of the class. The instantiation is handled by dependency injection.
     * @param requestQueue Volley queue for network request.
     * @param context App context
     */
    public TrajectoryNetworkSource(RequestQueue requestQueue, Context context) {
        this.requestQueue = requestQueue;
        this.context = context;
    }

    /**
     * Get the trajectory geojson from GeoServer. The layer is created by TrajectoryQueryAgent on start-up.
     *
     * @param onSuccessUpper Success callback, receives "" when there is no data for the range
     * @param onFailureUpper Failure callback
     * @param lowerbound Unix timestamp for the lower bound of the date range
     * @param upperbound Unix timestamp for the upper bound of the date range
     */
    public void getTrajectory(String accessToken, long lowerbound, long upperbound, Response.Listener<String> onSuccessUpper, Response.ErrorListener onFailureUpper) {
        String uri = HttpUrl.get(context.getString(uk.ac.cam.cares.jps.utils.R.string.host_with_port)).newBuilder()
                .addPathSegments(context.getString(uk.ac.cam.cares.jps.utils.R.string.geoserver_jwt_proxy_geoserver_twa_wfs))
                .addQueryParameter("service", "WFS")
                .addQueryParameter("version", "1.0.0")
                .addQueryParameter("request", "GetFeature")
                .addQueryParameter("typeName", "twa:trajectoryUserId")
                .addQueryParameter("outputFormat", "application/json")
                .addQueryParameter("viewparams", String.format(Locale.ENGLISH, "upperbound:%d;lowerbound:%d;", upperbound, lowerbound))
                .build().toString();
        LOGGER.info("Trajectory request: " + uri);

        final long start = System.currentTimeMillis();
        StringRequest request = new StringRequest(Request.Method.GET, uri, s -> {
            LOGGER.info("[TIMING] trajectoryUserId took " + (System.currentTimeMillis() - start) + "ms");
            try {
                JSONObject response = new JSONObject(s);
                onSuccessUpper.onResponse(response.getInt("totalFeatures") == 0 ? "" : response.toString());
            } catch (JSONException e) {
                LOGGER.error("Received invalid trajectory from GeoServer: " + s, e);
                onFailureUpper.onErrorResponse(new VolleyError("Geoserver error"));
            }
        }, onFailureUpper) {
            @Override
            public Map<String, String> getHeaders() {
                Map<String, String> headers = new HashMap<>();
                headers.put("Authorization", "Bearer " + accessToken);
                return headers;
            }
        };
        request.setRetryPolicy(new DefaultRetryPolicy(60000, 1, DefaultRetryPolicy.DEFAULT_BACKOFF_MULT));
        requestQueue.add(request);
    }

    /**
     * Gets the activity trajectory (layer trajectoryUserIdByActivity). Its features carry
     * activity_proportions, which the trips layer used by getTrajectory() does not. The map uses
     * these proportions to derive a dominant activity for colouring. The success callback
     * receives "" when there is no data for the range.
     */
    public void getActivityTrajectory(String accessToken, long lowerbound, long upperbound,
                                      Response.Listener<String> onSuccessUpper,
                                      Response.ErrorListener onFailureUpper) {
        String uri = HttpUrl.get(context.getString(uk.ac.cam.cares.jps.utils.R.string.host_with_port)).newBuilder()
                .addPathSegments(context.getString(uk.ac.cam.cares.jps.utils.R.string.geoserver_jwt_proxy_geoserver_twa_wfs))
                .addQueryParameter("service", "WFS")
                .addQueryParameter("version", "1.0.0")
                .addQueryParameter("request", "GetFeature")
                .addQueryParameter("typeName", "twa:trajectoryUserIdByActivity")
                .addQueryParameter("outputFormat", "application/json")
                .addQueryParameter("viewparams", String.format(Locale.ENGLISH, "upperbound:%d;lowerbound:%d;", upperbound, lowerbound))
                .build().toString();
        LOGGER.info("Activity trajectory request: " + uri);

        StringRequest request = new StringRequest(Request.Method.GET, uri, s -> {
            try {
                JSONObject response = new JSONObject(s);
                if (response.optInt("totalFeatures", 0) == 0) {
                    LOGGER.info("No activity trajectory found for range");
                    onSuccessUpper.onResponse("");
                } else {
                    onSuccessUpper.onResponse(response.toString());
                }
            } catch (JSONException e) {
                LOGGER.error("Received invalid activity trajectory from GeoServer: " + s);
                onFailureUpper.onErrorResponse(new VolleyError("Geoserver error"));
            }
        }, onFailureUpper) {
            @Override
            public Map<String, String> getHeaders() {
                Map<String, String> headers = new HashMap<>();
                headers.put("Authorization", "Bearer " + accessToken);
                return headers;
            }
        };
        request.setRetryPolicy(new DefaultRetryPolicy(60000, 2, DefaultRetryPolicy.DEFAULT_BACKOFF_MULT));
        requestQueue.add(request);
    }
}
