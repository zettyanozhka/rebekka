package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Automatic read-only badges; call capabilities remain independent of app metrics. */
public final class RebekkaServices {
    public static final String ORIGIN = "https://rebekka.zettiks.ru";
    private static final String PREFS = "rebekka_services_v1";
    private static final String KEY_ALIAS = "rebekka_services_token_v1";
    private static volatile boolean legacyBadgeRejected;

    private RebekkaServices() {}

    public interface Callback { void done(JSONObject result, String error); }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled() {
        return RebekkaAutomaticServices.hasAcceptedPrivacy();
    }

    /** Always-on display; automatic access does not depend on telemetry or Telegram enrollment. */
    public static boolean isBadgeDisplayEnabled() {
        return RebekkaAutomaticServices.hasAcceptedPrivacy();
    }

    public static boolean isBadgeAccessReady() {
        if (!RebekkaAutomaticServices.hasAcceptedPrivacy()) return false;
        RebekkaAutomaticServices.ensureAccess();
        return RebekkaAutomaticServices.badgeToken() != null || (!legacyBadgeRejected
                && prefs().getBoolean("consent", false) && prefs().contains("credential"));
    }

    public static void rejectBadgeAccess() {
        legacyBadgeRejected = true;
        RebekkaAutomaticServices.rejectBadgeToken();
    }

    /** Independent call preference. No account enrollment or metrics are involved. */
    public static boolean isCallBypassEnabled() {
        return prefs().getBoolean("call_bypass_enabled", true);
    }

    public static void setCallBypassEnabled(boolean enabled) {
        if (!prefs().edit().putBoolean("call_bypass_enabled", enabled).commit()) {
            throw new IllegalStateException("Could not save call preference");
        }
        if (!enabled) org.telegram.messenger.voip.VoIPService.stopRebekkaMediaRelayIfActive();
    }

    /** Both controls must be enabled; ordinary Telegram behavior is otherwise unchanged. */
    public static boolean isMediaRelayEnabled() {
        return RebekkaProxyBootstrap.isEnabled() && isCallBypassEnabled();
    }

    /** One short-lived, call-only capability, requested only when a native call starts.
     * No installation identifier, Telegram identity, enrollment or heartbeat is sent.
     * The returned cancellable request has a total deadline, including DNS and TLS. */
    public static okhttp3.Call requestCallAccess(Callback callback) {
        return RebekkaCallAccess.request((result, failureCode) ->
                AndroidUtilities.runOnUIThread(() -> callback.done(result, failureCode)));
    }

    private static SecretKey encryptionKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(KEY_ALIAS)) {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            generator.generateKey();
        }
        return ((KeyStore.SecretKeyEntry) store.getEntry(KEY_ALIAS, null)).getSecretKey();
    }

    private static String bearer() throws Exception {
        if (!RebekkaAutomaticServices.hasAcceptedPrivacy()) throw new IOException("Acceptance required");
        String automatic = RebekkaAutomaticServices.badgeToken();
        if (automatic != null) return automatic;
        if (legacyBadgeRejected || !prefs().getBoolean("consent", false)) throw new IOException("Badge access unavailable");
        String[] fields = prefs().getString("credential", "").split(":", 2);
        if (fields.length != 2) throw new IOException("Badge access unavailable");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, encryptionKey(),
                new GCMParameterSpec(128, Base64.decode(fields[0], Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(fields[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }

    /** Profile/media read admission. Shared writes use automatic app admission only,
     * never this method's legacy installation fallback or Telegram credentials. */
    static String sharedProfileReadBearer() throws Exception { return bearer(); }

    private static final okhttp3.OkHttpClient BADGE_CLIENT = new okhttp3.OkHttpClient.Builder()
            .proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(28, java.util.concurrent.TimeUnit.SECONDS).build();

    public static okhttp3.Call watchBadgeChanges(String revision, Callback callback) {
        if (revision == null || !revision.matches("[A-Za-z0-9_-]{0,160}")) {
            callback.done(null, "Invalid revision");
            return null;
        }
        return badgeRequest("/api/app/badges/changes?after=" + revision, null, 8192, callback);
    }

    public static okhttp3.Call requestBadgeBatch(java.util.List<Long> userIds, Callback callback) {
        try {
            if (userIds == null || userIds.isEmpty() || userIds.size() > 64) throw new IOException("Invalid batch");
            org.json.JSONArray ids = new org.json.JSONArray();
            for (long id : userIds) {
                if (id <= 0) throw new IOException("Invalid user");
                ids.put(Long.toString(id));
            }
            return badgeRequest("/api/app/badges/batch", new JSONObject().put("telegram_ids", ids).toString(), 1048576, callback);
        } catch (Exception ignored) { callback.done(null, "Invalid batch"); return null; }
    }

    public static okhttp3.Call requestBadgePeer(long userId, Callback callback) {
        if (userId <= 0) { callback.done(null, "Invalid user"); return null; }
        return badgeRequest("/api/app/badges/" + userId, null, 1048576, callback);
    }

    private static okhttp3.Call badgeRequest(String path, String body, int limit, Callback callback) {
        try {
            okhttp3.Request.Builder builder = new okhttp3.Request.Builder().url(ORIGIN + path)
                    .header("Cache-Control", "no-store").header("Accept", "application/json")
                    .header("Authorization", "Bearer " + bearer());
            if (body != null) builder.post(okhttp3.RequestBody.create(okhttp3.MediaType.get("application/json"), body));
            okhttp3.Call call = BADGE_CLIENT.newCall(builder.build());
            call.enqueue(new okhttp3.Callback() {
                @Override public void onFailure(okhttp3.Call ignored, IOException exception) { finish(null, "Unavailable"); }
                @Override public void onResponse(okhttp3.Call ignored, okhttp3.Response response) {
                    JSONObject result = null;
                    String error = "Unavailable";
                    try (okhttp3.Response value = response) {
                        if (!value.isSuccessful()) {
                            error = "HTTP " + value.code();
                            if (value.code() == 429) {
                                long delay = 60;
                                String retry = value.header("Retry-After");
                                if (retry != null && retry.matches("[0-9]{1,5}")) delay = Math.max(1, Math.min(3600, Long.parseLong(retry)));
                                result = new JSONObject().put("retry_after", delay);
                            }
                        }
                        else if (value.body() != null) {
                            try (InputStream input = value.body().byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                                byte[] buffer = new byte[8192]; int count;
                                while ((count = input.read(buffer)) != -1) {
                                    if (output.size() + count > limit) throw new IOException("Response too large");
                                    output.write(buffer, 0, count);
                                }
                                result = new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
                                error = null;
                            }
                        }
                    } catch (Exception ignoredError) { }
                    finish(result, error);
                }
                private void finish(JSONObject result, String error) {
                    AndroidUtilities.runOnUIThread(() -> callback.done(result, error));
                }
            });
            return call;
        } catch (Exception ignored) { AndroidUtilities.runOnUIThread(() -> callback.done(null, "Unavailable")); return null; }
    }
}
