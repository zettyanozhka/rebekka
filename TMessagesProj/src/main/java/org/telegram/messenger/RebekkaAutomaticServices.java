package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.ui.Components.RebekkaConsentDialog;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Accepted automatic badge access, app-open counts and explicitly disclosed own-account profiles.
 * No phone, contact list, message content or Telegram credential is read here.
 * The badge capability is memory-only and cannot authorize metrics/account/admin/call APIs.
 */
public final class RebekkaAutomaticServices {
    private static final String LAUNCH_ID = UUID.randomUUID().toString();
    private static final okhttp3.OkHttpClient CLIENT = new okhttp3.OkHttpClient.Builder()
            .proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS)
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build();
    private static volatile String token;
    private static volatile long expiresAt;
    private static boolean opened, inFlight, refreshAfterFlight;
    private static volatile boolean metricsReported;
    private static long generation, nextAttempt;
    private static long retryMillis = 1000;
    private static boolean disclosurePending;
    private static long nextProfileRefresh;
    private static String currentAccountsKey;
    private static java.lang.ref.WeakReference<Activity> currentActivity = new java.lang.ref.WeakReference<>(null);
    private static java.lang.ref.WeakReference<RebekkaConsentDialog> consentDialog = new java.lang.ref.WeakReference<>(null);
    private static final Runnable PROFILE_TICK = new Runnable() {
        @Override public void run() {
            AndroidUtilities.cancelRunOnUIThread(this);
            if (!opened || !hasAcceptedPrivacy() || ApplicationLoader.mainInterfacePaused) return;
            ensureAccess();
            AndroidUtilities.runOnUIThread(this, 60000);
        }
    };

    private RebekkaAutomaticServices() { }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("rebekka_services_v1", Context.MODE_PRIVATE);
    }

    public static boolean isMetricsEnabled() {
        return prefs().getBoolean("startup_metrics_enabled_v1", true);
    }

    private static long preferenceRevision() {
        return Math.max(1, prefs().getLong("automatic_preference_revision_v1", 1));
    }

    public static boolean hasAcceptedPrivacy() {
        return prefs().getBoolean("automatic_privacy_acceptance_v2", false);
    }

    /** Non-sensitive readiness flags for diagnostics; no identifier or capability is exposed. */
    public static boolean hasAutomaticBadgeAccess() { return badgeToken() != null; }
    public static boolean hasReportedMetricsPreference() { return metricsReported; }

    /** UI thread. Local opt-out is immediate; an offline deletion request retries on the next open. */
    public static void setMetricsEnabled(boolean enabled) {
        if (isMetricsEnabled() == enabled) return;
        long revision = preferenceRevision();
        if (revision == Long.MAX_VALUE) return;
        if (!prefs().edit().putBoolean("startup_metrics_enabled_v1", enabled)
                .putLong("automatic_preference_revision_v1", revision + 1).commit()) return;
        generation++;
        RebekkaAnnouncements.onAccessChanged(null, 0);
        RebekkaPrivateUpdates.onAccessChanged(null, 0);
        metricsReported = false;
        nextAttempt = 0;
        if (inFlight) refreshAfterFlight = true;
        else ensureAccess();
    }

    /** Different from the old, potentially account-enrolled installation identifier. */
    private static synchronized String installationId() {
        String id = prefs().getString("automatic_installation_v1", "");
        try { if (UUID.fromString(id).toString().equals(id)) return id; }
        catch (IllegalArgumentException ignored) { }
        id = UUID.randomUUID().toString();
        if (!prefs().edit().putString("automatic_installation_v1", id).commit()) return null;
        return id;
    }

    /** Called by the visible main Activity, never by a background push/service process. */
    public static void onAppOpened(Activity activity) {
        RebekkaSharedProfiles.onOwnAccountsChanged();
        opened = true;
        if (hasAcceptedPrivacy()) { ensureAccess(); PROFILE_TICK.run(); return; }
        if (activity == null) return;
        RebekkaConsentDialog previous = consentDialog.get();
        if (previous != null && previous.isShowing() && previous.getOwnerActivity() == activity) return;
        if (disclosurePending && currentActivity.get() == activity) return;
        currentActivity = new java.lang.ref.WeakReference<>(activity);
        disclosurePending = true;
        java.lang.ref.WeakReference<Activity> reference = new java.lang.ref.WeakReference<>(activity);
        AndroidUtilities.runOnUIThread(() -> {
            Activity owner = reference.get();
            if (owner != currentActivity.get()) return;
            disclosurePending = false;
            if (owner == null || owner.isFinishing() || owner.isDestroyed() || ApplicationLoader.mainInterfacePaused) return;
            try {
                RebekkaConsentDialog screen = new RebekkaConsentDialog(owner, () -> {
                    if (!prefs().edit().putBoolean("automatic_privacy_acceptance_v2", true).commit()) return false;
                    ensureAccess();
                    PROFILE_TICK.run();
                    return true;
                });
                consentDialog = new java.lang.ref.WeakReference<>(screen);
                screen.show();
            } catch (Exception ignored) { owner.finish(); }
        }, 900);
    }

    static String badgeToken() {
        return hasAcceptedPrivacy() && SystemClock.elapsedRealtime() < expiresAt ? token : null;
    }

    /** Only this device's activated accounts, never contacts or another person's profile. */
    private static JSONArray ownProfiles() throws Exception {
        JSONArray result = new JSONArray();
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        for (int account : org.telegram.messenger.RebekkaAccountRegistry.iterationSlots()) {
            UserConfig config = UserConfig.getInstance(account);
            if (!config.isClientActivated()) continue;
            org.telegram.tgnet.TLRPC.User user = config.getCurrentUser();
            if (user == null || user.id <= 0 || user.id > 9999999999999999L || !seen.add(user.id)) continue;
            String username = UserObject.getPublicUsername(user);
            if (username == null || !username.matches("[A-Za-z0-9_]{0,32}")) username = "";
            String name = ((user.first_name == null ? "" : user.first_name) + " " + (user.last_name == null ? "" : user.last_name)).trim();
            name = name.replaceAll("[\\x00-\\x1f\\x7f-\\x9f]", " ");
            if (name.codePointCount(0, name.length()) > 128) name = name.substring(0, name.offsetByCodePoints(0, 128));
            result.put(new JSONObject().put("telegram_id", Long.toString(user.id)).put("username", username).put("display_name", name));
        }
        return result;
    }

    /** UI thread. No bootstrap/profile/badge lookup is allowed before actual acceptance. */
    static void ensureAccess() {
        invalidateChangedAccounts();
        if (!opened || !hasAcceptedPrivacy() || ApplicationLoader.mainInterfacePaused) return;
        if (inFlight || SystemClock.elapsedRealtime() < nextAttempt) return;
        if (badgeToken() != null && expiresAt - SystemClock.elapsedRealtime() > 60000 && metricsReported
                && (!isMetricsEnabled() || SystemClock.elapsedRealtime() < nextProfileRefresh)) return;
        final String installation = installationId();
        if (installation == null) { nextAttempt = SystemClock.elapsedRealtime() + 30000; return; }
        final boolean metrics = isMetricsEnabled();
        final long requestGeneration = generation;
        final JSONObject body = new JSONObject();
        try {
            body.put("version", 1).put("installation_id", installation).put("launch_id", LAUNCH_ID)
                    .put("app_version", BuildVars.BUILD_VERSION_STRING).put("metrics_enabled", metrics)
                    .put("preference_revision", preferenceRevision())
                    .put("profile_consent", metrics).put("profiles", metrics ? ownProfiles() : new JSONArray());
        } catch (Exception ignored) { return; }
        inFlight = true;
        okhttp3.Request request = new okhttp3.Request.Builder().url(RebekkaServices.ORIGIN + "/api/app/bootstrap")
                .header("Cache-Control", "no-store").header("Accept", "application/json")
                .post(okhttp3.RequestBody.create(okhttp3.MediaType.get("application/json"), body.toString())).build();
        CLIENT.newCall(request).enqueue(new okhttp3.Callback() {
            @Override public void onFailure(okhttp3.Call call, IOException error) { finish(null, 0, 0); }
            @Override public void onResponse(okhttp3.Call call, okhttp3.Response response) {
                String credential = null;
                String announcementsCredential = null;
                int announcementsLifetime = 0;
                String privateCredential = null;
                int privateLifetime = 0;
                int lifetime = 0;
                long retry = 0;
                try (okhttp3.Response value = response) {
                    if (value.code() == 429) {
                        String delay = value.header("Retry-After");
                        if (delay != null && delay.matches("[0-9]{1,5}")) retry = Math.max(1, Math.min(3600, Long.parseLong(delay))) * 1000;
                    }
                    if (!value.isSuccessful() || value.body() == null) throw new IOException("Unavailable");
                    try (InputStream input = value.body().byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                        byte[] buffer = new byte[1024]; int count;
                        while ((count = input.read(buffer)) != -1) {
                            if (output.size() + count > 8192) throw new IOException("Response too large");
                            output.write(buffer, 0, count);
                        }
                        JSONObject parsed = new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
                        JSONArray scopes = parsed.optJSONArray("scopes");
                        int expiry = parsed.optInt("expires_in");
                        String candidate = parsed.optString("access_token");
                        if (!"Bearer".equals(parsed.optString("token_type")) || scopes == null || scopes.length() != 1
                                || !"badges:read".equals(scopes.optString(0)) || !candidate.matches("[A-Za-z0-9_-]{32,128}")
                                || expiry < 60 || expiry > 7200) throw new IOException("Invalid badge access");
                        credential = candidate;
                        lifetime = expiry;
                        String noticeToken = parsed.optString("announcements_access_token");
                        int noticeExpiry = parsed.optInt("announcements_expires_in");
                        if ("announcements:read".equals(parsed.optString("announcements_scope"))
                                && noticeToken.matches("[A-Za-z0-9_-]{32,128}") && noticeExpiry >= 60 && noticeExpiry <= 7200) {
                            announcementsCredential = noticeToken; announcementsLifetime = noticeExpiry;
                        }
                        String personalToken = parsed.optString("private_updates_access_token");
                        int personalExpiry = parsed.optInt("private_updates_expires_in");
                        if (metrics && "private_updates:read".equals(parsed.optString("private_updates_scope"))
                                && personalToken.matches("[A-Za-z0-9_-]{32,128}") && personalExpiry >= 60 && personalExpiry <= 7200) {
                            privateCredential = personalToken; privateLifetime = personalExpiry;
                        }
                    }
                } catch (Exception ignored) { }
                finish(credential, lifetime, retry, announcementsCredential, announcementsLifetime, privateCredential, privateLifetime);
            }
            private void finish(String credential, int lifetime, long retry) {
                finish(credential, lifetime, retry, null, 0, null, 0);
            }
            private void finish(String credential, int lifetime, long retry, String noticeToken, int noticeLifetime,
                                String personalToken, int personalLifetime) {
                AndroidUtilities.runOnUIThread(() -> {
                    inFlight = false;
                    if (requestGeneration == generation) {
                        if (credential != null) {
                            token = credential;
                            expiresAt = SystemClock.elapsedRealtime() + lifetime * 1000L;
                            metricsReported = true;
                            nextProfileRefresh = SystemClock.elapsedRealtime() + 300000;
                            retryMillis = 1000;
                            nextAttempt = 0;
                            RebekkaBadges.onAutomaticAccessChanged();
                            RebekkaAnnouncements.onAccessChanged(noticeToken, noticeLifetime);
                            RebekkaPrivateUpdates.onAccessChanged(personalToken, personalLifetime);
                        } else {
                            nextAttempt = SystemClock.elapsedRealtime() + Math.max(retryMillis, retry);
                            retryMillis = Math.min(60000, retryMillis * 2);
                            if (!ApplicationLoader.mainInterfacePaused) AndroidUtilities.runOnUIThread(RebekkaAutomaticServices::ensureAccess, Math.max(retryMillis, retry));
                        }
                    }
                    if (refreshAfterFlight) { refreshAfterFlight = false; ensureAccess(); }
                });
            }
        });
    }

    static void rejectBadgeToken() {
        token = null;
        expiresAt = 0;
        nextAttempt = SystemClock.elapsedRealtime() + 2000;
        AndroidUtilities.runOnUIThread(RebekkaAutomaticServices::ensureAccess, 2000);
    }

    /** Only local own-account membership; invalidate queued targeted notices on logout.
     * No raw membership key is persisted or logged. */
    private static String ownAccountsKey() {
        java.util.TreeSet<Long> ids = new java.util.TreeSet<>();
        for (int account : org.telegram.messenger.RebekkaAccountRegistry.iterationSlots()) {
            UserConfig config = UserConfig.getInstance(account);
            if (config.isClientActivated() && config.getClientUserId() > 0) ids.add(config.getClientUserId());
        }
        return ids.toString();
    }
    /** Invalidate local capabilities even while background networking is paused. */
    private static void invalidateChangedAccounts() {
        String accountsKey = ownAccountsKey();
        if (accountsKey.equals(currentAccountsKey)) return;
        currentAccountsKey = accountsKey;
        generation++;
        metricsReported = false;
        nextAttempt = 0;
        RebekkaAnnouncements.onAccessChanged(null, 0);
        RebekkaPrivateUpdates.onAccessChanged(null, 0);
        if (inFlight) refreshAfterFlight = true;
    }

    public static void onOwnAccountsChanged() {
        RebekkaSharedProfiles.onOwnAccountsChanged();
        invalidateChangedAccounts();
        ensureAccess();
    }
}
