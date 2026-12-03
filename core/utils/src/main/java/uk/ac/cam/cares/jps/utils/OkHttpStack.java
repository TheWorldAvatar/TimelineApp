package uk.ac.cam.cares.jps.utils;

import com.android.volley.AuthFailureError;
import com.android.volley.Header;
import com.android.volley.Request;
import com.android.volley.toolbox.BaseHttpStack;
import com.android.volley.toolbox.HttpResponse;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Volley HTTP stack backed by OkHttp, so that DNS resolution can be overridden.
 *
 * Why: the prod stack sits behind Cloudflare, which aborts any request that takes longer than 100 s (HTTP 524).
 * With {@link #withHostOverride}, requests for the normal hostname (e.g. timeline.theworldavatar.io) are sent
 * straight to the origin server's IP instead of to Cloudflare. The URL, the TLS SNI, the certificate check and the
 * Host header all still use the hostname, so nginx and its certificate on the server behave exactly as before.
 * Only the IP the TCP connection goes to changes.
 */
public class OkHttpStack extends BaseHttpStack {
    private final OkHttpClient client;

    public OkHttpStack(OkHttpClient client) {
        this.client = client;
    }

    /**
     * @param hostname the hostname used in the app's URLs (host part of host_with_port)
     * @param originIp the origin server's IP; if null or blank, normal DNS is used for everything
     */
    public static OkHttpStack withHostOverride(String hostname, String originIp) {
        OkHttpClient.Builder builder = new OkHttpClient.Builder();
        if (originIp != null && !originIp.isBlank()) {
            final String ip = originIp.trim();
            builder.dns(new Dns() {
                @Override
                public List<InetAddress> lookup(String host) throws java.net.UnknownHostException {
                    if (host.equalsIgnoreCase(hostname)) {
                        // Literal IP address: parsed locally, no DNS query is made.
                        return Collections.singletonList(InetAddress.getByName(ip));
                    }
                    return Dns.SYSTEM.lookup(host); // every other host resolves normally
                }
            });
        }
        return new OkHttpStack(builder.build());
    }

    @Override
    public HttpResponse executeRequest(Request<?> request, Map<String, String> additionalHeaders)
            throws IOException, AuthFailureError {
        // Volley's per-request timeout (from the RetryPolicy) is applied to this call.
        int timeoutMs = request.getTimeoutMs();
        OkHttpClient perRequest = client.newBuilder()
                .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build();

        okhttp3.Request.Builder builder = new okhttp3.Request.Builder().url(request.getUrl());

        Map<String, String> headers = new HashMap<>(request.getHeaders());
        headers.putAll(additionalHeaders);
        for (Map.Entry<String, String> h : headers.entrySet()) {
            builder.header(h.getKey(), h.getValue());
        }

        byte[] body = request.getBody();
        RequestBody requestBody = null;
        if (body != null) {
            requestBody = RequestBody.create(body, MediaType.parse(request.getBodyContentType()));
        }

        switch (request.getMethod()) {
            case Request.Method.DEPRECATED_GET_OR_POST:
                builder.method(body != null ? "POST" : "GET", requestBody);
                break;
            case Request.Method.GET:
                builder.get();
                break;
            case Request.Method.HEAD:
                builder.head();
                break;
            case Request.Method.DELETE:
                builder.delete(requestBody);
                break;
            case Request.Method.OPTIONS:
                builder.method("OPTIONS", null);
                break;
            case Request.Method.TRACE:
                builder.method("TRACE", null);
                break;
            case Request.Method.POST:
                builder.post(requestBody != null ? requestBody : RequestBody.create(new byte[0], null));
                break;
            case Request.Method.PUT:
                builder.put(requestBody != null ? requestBody : RequestBody.create(new byte[0], null));
                break;
            case Request.Method.PATCH:
                builder.patch(requestBody != null ? requestBody : RequestBody.create(new byte[0], null));
                break;
            default:
                throw new IllegalStateException("Unknown method type.");
        }

        Response response = perRequest.newCall(builder.build()).execute();

        List<Header> responseHeaders = new ArrayList<>();
        for (int i = 0; i < response.headers().size(); i++) {
            responseHeaders.add(new Header(response.headers().name(i), response.headers().value(i)));
        }
        ResponseBody responseBody = response.body();
        int contentLength = responseBody == null ? -1 : (int) responseBody.contentLength(); // -1 = unknown
        InputStream stream = responseBody == null ? null : responseBody.byteStream();
        return new HttpResponse(response.code(), responseHeaders, contentLength, stream);
    }
}