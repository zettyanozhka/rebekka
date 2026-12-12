package org.telegram.messenger;

import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.rebekka.RebekkaUpdateManifest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.concurrent.TimeUnit;

/** Separate opt-in device-bound channel. Capabilities and eligibility never enter disk, URLs or logs.
 * The server freezes existing consenting installations; self-reported Telegram IDs are not login proof.
 */
public final class RebekkaPrivateUpdates {
    public interface Callback { void done(RebekkaUpdateManifest release); }
    private static final int MAX_RELEASES = 32;
    private static final int MAX_FEED_BYTES = 512 * 1024;
    private static final okhttp3.OkHttpClient CLIENT = new okhttp3.OkHttpClient.Builder()
            .proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(12, TimeUnit.SECONDS)
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build();
    private static String token;
    private static long expiresAt, generation;
    private static final HashMap<String, String> ELIGIBLE = new HashMap<>();
    private RebekkaPrivateUpdates() { }

    static void onAccessChanged(String credential, int lifetime) {
        synchronized (RebekkaPrivateUpdates.class) {
            generation++;
            token = credential;
            expiresAt = credential == null ? 0 : SystemClock.elapsedRealtime() + lifetime * 1000L;
            ELIGIBLE.clear();
        }
        if (credential == null) {
            org.telegram.messenger.rebekka.RebekkaApkDownloader.Snapshot active = org.telegram.messenger.rebekka.RebekkaApkDownloader.snapshot();
            if (active.release != null && active.release.isPrivate()) org.telegram.messenger.rebekka.RebekkaApkDownloader.cancel();
        }
        AndroidUtilities.runOnUIThread(RebekkaUpdates::onPrivateAccessChanged);
    }

    public static synchronized boolean isAllowed(RebekkaUpdateManifest release) {
        return release != null && (!release.isPrivate() || (RebekkaAutomaticServices.hasAcceptedPrivacy()
                && RebekkaAutomaticServices.isMetricsEnabled() && token != null && SystemClock.elapsedRealtime() < expiresAt
                && release.sha256.equals(ELIGIBLE.get(release.privateReleaseId))));
    }

    public static synchronized String authorization(RebekkaUpdateManifest release) throws IOException {
        if (release == null || !release.isPrivate() || !isAllowed(release)) throw new IOException("Private access unavailable");
        return "Bearer " + token;
    }

    static java.util.ArrayList<RebekkaUpdateManifest> parseFeed(String json) throws Exception {
        if (json == null || json.getBytes(StandardCharsets.UTF_8).length > MAX_FEED_BYTES) throw new IOException();
        JSONArray updates = new JSONObject(json).getJSONArray("updates");
        if (updates.length() > MAX_RELEASES) throw new IOException();
        java.util.ArrayList<RebekkaUpdateManifest> releases = new java.util.ArrayList<>();
        for (int i = 0; i < updates.length(); i++) {
            JSONObject update = updates.getJSONObject(i);
            JSONObject manifest = new JSONObject(update.getJSONObject("manifest").toString());
            manifest.put("private_release_id", update.getString("id"));
            manifest.put("custom_title", update.getString("custom_title"));
            // Private media has its own authorization model; never load a public embed here.
            if (manifest.isNull("media")) manifest.remove("media");
            RebekkaUpdateManifest release = RebekkaUpdateManifest.parse(manifest.toString());
            if (!release.isPrivate()) throw new IOException();
            releases.add(release);
        }
        return releases;
    }

    static void request(Callback callback) {
        final String credential; final long requestGeneration;
        synchronized (RebekkaPrivateUpdates.class) {
            if (token == null || SystemClock.elapsedRealtime() >= expiresAt || !RebekkaAutomaticServices.isMetricsEnabled()) {
                callback.done(null); return;
            }
            credential = token; requestGeneration = generation;
        }
        okhttp3.Request request = new okhttp3.Request.Builder().url(RebekkaServices.ORIGIN + "/api/app/private-updates")
                .header("Authorization", "Bearer " + credential).header("Cache-Control", "no-store")
                .header("Accept", "application/json").build();
        CLIENT.newCall(request).enqueue(new okhttp3.Callback() {
            public void onFailure(okhttp3.Call call, IOException error) { finish(null); }
            public void onResponse(okhttp3.Call call, okhttp3.Response response) {
                java.util.ArrayList<RebekkaUpdateManifest> releases = null;
                try (okhttp3.Response value = response) {
                    if (value.code() != 200 || value.body() == null || value.body().contentLength() > MAX_FEED_BYTES) throw new IOException();
                    try (InputStream input = value.body().byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                        byte[] buffer = new byte[4096]; int count;
                        while ((count = input.read(buffer)) != -1) {
                            if (output.size() + count > MAX_FEED_BYTES) throw new IOException();
                            output.write(buffer, 0, count);
                        }
                        releases = parseFeed(new String(output.toByteArray(), StandardCharsets.UTF_8));
                    }
                } catch (Exception ignored) { releases = null; }
                finish(releases);
            }
            private void finish(java.util.ArrayList<RebekkaUpdateManifest> releases) {
                RebekkaUpdateManifest best = null;
                synchronized (RebekkaPrivateUpdates.class) {
                    if (generation != requestGeneration || SystemClock.elapsedRealtime() >= expiresAt) { callback.done(null); return; }
                    // Failed checks revoke stale eligibility, not silently retain a withdrawn private APK.
                    ELIGIBLE.clear();
                    if (releases != null) for (RebekkaUpdateManifest release : releases) {
                        ELIGIBLE.put(release.privateReleaseId, release.sha256);
                        if (best == null || release.versionCode > best.versionCode) best = release;
                    }
                }
                callback.done(best);
            }
        });
    }
}
