package org.telegram.messenger.rebekka;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Anonymous HTTPS GET only. No redirects, identifiers, credentials, uploads or APK execution. */
public final class RebekkaUpdateTransport {
    public interface Callback { void done(RebekkaUpdateManifest release); }
    private RebekkaUpdateTransport() { }

    public static Call request(Callback callback) {
        // One cancellable OkHttp call owns both attempts and the 12-second whole-call
        // deadline. A working original host does not wait for or contact the mirror.
        return requestMirrors(clientBuilder(), productionRequest(), mirrorRequest(), callback);
    }

    static OkHttpClient.Builder clientBuilder() {
        return new OkHttpClient.Builder()
                .proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(true).callTimeout(12, TimeUnit.SECONDS)
                .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS);
    }

    static Request productionRequest() {
        return manifestRequest(RebekkaUpdateManifest.MANIFEST_URL);
    }

    static Request mirrorRequest() {
        return manifestRequest(RebekkaUpdateManifest.MIRROR_MANIFEST_URL);
    }

    private static Request manifestRequest(String url) {
        if (!RebekkaUpdateManifest.isTrustedManifestUrl(url)) throw new IllegalArgumentException("Untrusted release origin");
        return new Request.Builder().url(url)
                .header("Cache-Control", "no-cache").header("Accept", "application/json")
                .get().build();
    }

    // Package-private loopback seam exercises the actual fallback under one call deadline.
    // Production has no caller-controlled URL: it passes only the two fixed requests above.
    static Call requestMirrors(OkHttpClient.Builder builder, Request primary, Request mirror, Callback callback) {
        OkHttpClient client = builder.addInterceptor(chain -> {
            IOException unavailable = null;
            for (Request candidate : new Request[]{primary, mirror}) {
                if (chain.call().isCanceled()) throw new IOException("Release check cancelled");
                try (Response response = chain.proceed(candidate)) {
                    RebekkaUpdateManifest release = readRelease(response);
                    String source = candidate.url().toString();
                    if (RebekkaUpdateManifest.isTrustedManifestUrl(source)) release = release.atManifestOrigin(source);
                    byte[] data = release.toJson().getBytes(StandardCharsets.UTF_8);
                    return response.newBuilder().removeHeader("Content-Encoding")
                            .header("Content-Length", Integer.toString(data.length))
                            .body(ResponseBody.create(MediaType.parse("application/json; charset=utf-8"), data)).build();
                } catch (IOException failed) {
                    unavailable = failed;
                } catch (Exception invalidResponse) {
                    unavailable = new IOException("Invalid release metadata");
                }
            }
            throw unavailable == null ? new IOException("Release unavailable") : unavailable;
        }).build();
        return request(client, primary, callback);
    }

    private static RebekkaUpdateManifest readRelease(Response value) throws Exception {
        if (value.code() != 200 || value.body() == null
                || value.body().contentLength() > RebekkaUpdateManifest.MAX_RESPONSE_BYTES) {
            throw new IOException("Release unavailable");
        }
        try (InputStream input = value.body().byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (output.size() + count > RebekkaUpdateManifest.MAX_RESPONSE_BYTES) throw new IOException("Response too large");
                output.write(buffer, 0, count);
            }
            String json = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(output.toByteArray())).toString();
            RebekkaUpdateManifest release = RebekkaUpdateManifest.parse(json);
            if (release.isPrivate()) throw new IOException("Private release in public channel");
            return release;
        }
    }

    // Package-private local transport seam: production only uses the two fixed HTTPS URLs above.
    static Call request(OkHttpClient client, Request request, Callback callback) {
        Call call = client.newCall(request);
        call.enqueue(new okhttp3.Callback() {
            @Override public void onFailure(Call ignored, IOException error) { finish(null); }
            @Override public void onResponse(Call ignored, Response response) {
                RebekkaUpdateManifest release = null;
                try (Response value = response) {
                    release = readRelease(value);
                } catch (Exception invalidResponse) { }
                finish(release);
            }

            private void finish(RebekkaUpdateManifest release) {
                client.connectionPool().evictAll();
                client.dispatcher().executorService().shutdown();
                callback.done(release);
            }
        });
        return call;
    }
}
