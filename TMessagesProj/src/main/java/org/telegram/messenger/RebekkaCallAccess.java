package org.telegram.messenger;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.ProtocolException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** One bounded, identity-free call capability. Never stores tokens or raw network errors. */
final class RebekkaCallAccess {
    interface Callback { void done(JSONObject result, String failureCode); }

    private RebekkaCallAccess() {}

    static OkHttpClient.Builder clientBuilder() {
        return new OkHttpClient.Builder()
                .proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
                // Allow OkHttp to try another address returned by the platform resolver if
                // connecting to the first address fails. This does not relax TLS or follow
                // redirects, and the entire operation (all routes and response) is bounded.
                .retryOnConnectionFailure(true).callTimeout(10, TimeUnit.SECONDS)
                .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS);
    }

    static Call request(Callback callback) {
        return request(clientBuilder().build(), productionRequest(), callback);
    }

    static Request productionRequest() {
        return new Request.Builder().url("https://rebekka.zettiks.ru/api/app/call-access")
                .header("Cache-Control", "no-store").header("Accept", "application/json")
                // A failed connection may try the next IP *before* sending. Never
                // replay this POST after sending it or after an HTTP 408/503.
                .post(new okhttp3.RequestBody() {
                    @Override public okhttp3.MediaType contentType() { return okhttp3.MediaType.get("application/json"); }
                    @Override public long contentLength() { return 13; }
                    @Override public boolean isOneShot() { return true; }
                    @Override public void writeTo(okio.BufferedSink sink) throws IOException { sink.writeUtf8("{\"version\":1}"); }
                })
                .build();
    }

    // Package-private transport seam for host tests; production always uses the fixed HTTPS request above.
    static Call request(OkHttpClient client, Request request, Callback callback) {
        Call call = client.newCall(request);
        call.enqueue(new okhttp3.Callback() {
            @Override public void onFailure(Call failed, IOException error) {
                finish(null, failureCode(error, failed.isCanceled()));
            }

            @Override public void onResponse(Call ignored, Response response) {
                JSONObject result = null;
                String failure = null;
                try (Response value = response) {
                    if (!value.isSuccessful()) {
                        failure = "RKC-001-H" + value.code();
                    } else if (value.body() == null) {
                        failure = "RKC-001-RESPONSE";
                    } else {
                        try (InputStream input = value.body().byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                            byte[] buffer = new byte[1024];
                            int count;
                            while ((count = input.read(buffer)) != -1) {
                                if (output.size() + count > 8192) {
                                    failure = "RKC-001-RESPONSE";
                                    break;
                                }
                                output.write(buffer, 0, count);
                            }
                            if (failure == null) {
                                JSONObject parsed = new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
                                if (!"call-media".equals(parsed.optString("scope"))
                                        || !"Bearer".equals(parsed.optString("token_type"))
                                        || !parsed.optString("access_token").matches("[A-Za-z0-9_-]{32,128}")
                                        || parsed.optInt("expires_in") < 7200) {
                                    failure = "RKC-001-RESPONSE";
                                } else {
                                    result = parsed;
                                }
                            }
                        }
                    }
                } catch (IOException error) {
                    failure = failureCode(error, ignored.isCanceled());
                } catch (Exception invalidResponse) {
                    failure = "RKC-001-RESPONSE";
                }
                finish(result, failure);
            }

            private void finish(JSONObject result, String failure) {
                client.connectionPool().evictAll();
                client.dispatcher().executorService().shutdown();
                callback.done(result, result == null ? (failure == null ? "RKC-001-NETWORK" : failure) : null);
            }
        });
        return call;
    }

    /** Closed vocabulary only: no hostnames, certificate text, status bodies or bearer data. */
    static String failureCode(IOException error, boolean canceled) {
        if (error instanceof InterruptedIOException) return "RKC-001-TIMEOUT";
        if (canceled) return "RKC-001-CANCELED";
        Throwable cause = error;
        for (int depth = 0; cause != null && depth < 8; depth++) {
            if (cause instanceof UnknownHostException) return "RKC-001-DNS";
            if (cause instanceof SSLPeerUnverifiedException) return "RKC-001-CERTIFICATE";
            if (cause instanceof SSLException) return "RKC-001-TLS";
            if (cause instanceof InterruptedIOException) return "RKC-001-TIMEOUT";
            if (cause instanceof ConnectException || cause instanceof NoRouteToHostException) return "RKC-001-CONNECT";
            if (cause instanceof ProtocolException) return "RKC-001-PROTOCOL";
            if (cause.getCause() == cause) break;
            cause = cause.getCause();
        }
        return "RKC-001-NETWORK";
    }
}
