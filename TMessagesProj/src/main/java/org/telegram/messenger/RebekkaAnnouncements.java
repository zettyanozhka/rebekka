package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.ui.Components.RebekkaMessageSheet;
import org.telegram.ui.VoIPFragment;
import org.telegram.messenger.voip.VoIPService;
import org.telegram.ui.LaunchActivity;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.concurrent.TimeUnit;

/** Foreground in-app notices, not Telegram messages or background push.
 * Separate memory-only capability, no badge/call/metrics/admin authority.
 */
public final class RebekkaAnnouncements {
    private static final okhttp3.OkHttpClient CLIENT = new okhttp3.OkHttpClient.Builder()
            .proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS)
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build();
    private static WeakReference<Activity> activity = new WeakReference<>(null);
    private static WeakReference<RebekkaMessageSheet> sheet = new WeakReference<>(null);
    private static String token;
    private static long expiresAt, generation, nextFetch, presentAfter;
    private static boolean inFlight, pausing;
    private static final ArrayList<Notice> pending = new ArrayList<>();
    private static final Runnable TICK = new Runnable() {
        @Override public void run() {
            AndroidUtilities.cancelRunOnUIThread(this);
            if (activity.get() == null || ApplicationLoader.mainInterfacePaused) return;
            if (RebekkaAutomaticServices.hasAcceptedPrivacy()) {
                RebekkaAutomaticServices.ensureAccess();
                if (SystemClock.elapsedRealtime() >= nextFetch) fetch();
                present();
            }
            AndroidUtilities.runOnUIThread(this, 2000);
        }
    };
    private RebekkaAnnouncements() { }
    public static void onAppResumed(Activity owner) {
        activity = new WeakReference<>(owner); pausing = false;
        presentAfter = SystemClock.elapsedRealtime() + 6000; TICK.run();
    }
    public static void onAppPaused(Activity owner) {
        if (activity.get() != owner) return;
        activity.clear(); AndroidUtilities.cancelRunOnUIThread(TICK);
        RebekkaMessageSheet current = sheet.get();
        if (current != null && current.isShowing()) { pausing = true; current.dismiss(); pausing = false; }
    }
    static void onAccessChanged(String credential, int lifetime) {
        generation++; token = credential;
        expiresAt = credential == null ? 0 : SystemClock.elapsedRealtime() + lifetime * 1000L;
        nextFetch = 0; pending.clear();
        if (credential == null) {
            RebekkaMessageSheet current = sheet.get();
            if (current != null && current.isShowing()) { pausing = true; current.dismiss(); pausing = false; }
        }
        if (activity.get() != null) TICK.run();
    }
    private static android.content.SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("rebekka_announcements_v1", Context.MODE_PRIVATE);
    }
    private static LinkedHashSet<String> seen() {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        try {
            JSONArray values = new JSONArray(prefs().getString("seen_ids", "[]"));
            for (int i = Math.max(0, values.length() - 256); i < values.length(); i++) {
                String id = values.optString(i); if (validId(id)) result.add(id);
            }
        } catch (Exception ignored) { }
        return result;
    }
    private static void remember(String id) {
        LinkedHashSet<String> values = seen(); values.remove(id); values.add(id);
        while (values.size() > 256) values.remove(values.iterator().next());
        prefs().edit().putString("seen_ids", new JSONArray(values).toString()).apply();
    }
    private static boolean validId(String value) {
        return value != null && value.matches("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}");
    }
    private static String text(JSONObject value, String key, int maximum, boolean empty) throws Exception {
        Object raw = value.opt(key);
        if (!(raw instanceof String)) throw new IOException("Invalid notice");
        String result = (String) raw;
        if ((!empty && result.trim().isEmpty()) || result.length() > maximum) throw new IOException("Invalid notice");
        for (int i = 0; i < result.length(); i++) {
            char c = result.charAt(i);
            if ((c < 32 && c != '\n' && c != '\t') || (c >= 127 && c <= 159)
                    || (c >= 0x202a && c <= 0x202e) || (c >= 0x2066 && c <= 0x2069)) throw new IOException("Invalid notice");
            if (Character.isHighSurrogate(c)) {
                if (++i >= result.length() || !Character.isLowSurrogate(result.charAt(i))) throw new IOException("Invalid notice");
            } else if (Character.isLowSurrogate(c)) throw new IOException("Invalid notice");
        }
        return result;
    }
    private static final class Notice {
        final String id, title, body;
        final RebekkaMessageSheet.Media media;
        final long expiresAtSeconds;
        final long expiresElapsed;
        boolean expired() { return System.currentTimeMillis() / 1000L >= expiresAtSeconds || SystemClock.elapsedRealtime() >= expiresElapsed; }
        Notice(JSONObject value, String credential) throws Exception {
            id = text(value, "id", 36, false); if (!validId(id)) throw new IOException("Invalid notice ID");
            title = text(value, "title", 240, false); body = text(value, "text", 8000, true);
            Object created = value.opt("created_at"), expiry = value.opt("expires_at");
            if (!(created instanceof Integer || created instanceof Long) || !(expiry instanceof Integer || expiry instanceof Long)) throw new IOException("Invalid notice expiry");
            long createdAt = ((Number) created).longValue(); expiresAtSeconds = ((Number) expiry).longValue();
            if (createdAt <= 0 || expiresAtSeconds != createdAt + 86400L) throw new IOException("Invalid notice expiry");
            expiresElapsed = SystemClock.elapsedRealtime() + Math.max(0, Math.min(86400L, expiresAtSeconds - System.currentTimeMillis() / 1000L)) * 1000L;
            JSONObject attachment = value.optJSONObject("media");
            if (attachment == null) { media = null; return; }
            String type = attachment.optString("type"), mime = attachment.optString("mime"), path = attachment.optString("url");
            Object rawSize = attachment.opt("bytes");
            if (!(rawSize instanceof Integer || rawSize instanceof Long)) throw new IOException("Invalid notice media");
            long size = ((Number) rawSize).longValue();
            if (!path.equals("/api/app/announcements/" + id + "/media") || size < 1 || size > 25 * 1024 * 1024
                    || !("image".equals(type) && ("image/png".equals(mime) || "image/jpeg".equals(mime) || "image/webp".equals(mime))
                    || "video".equals(type) && "video/mp4".equals(mime))) throw new IOException("Invalid notice media");
            media = new RebekkaMessageSheet.Media(RebekkaServices.ORIGIN + path, mime, size,
                    Collections.singletonMap("Authorization", "Bearer " + credential));
        }
    }
    private static void fetch() {
        if (inFlight || token == null || SystemClock.elapsedRealtime() >= expiresAt) return;
        nextFetch = SystemClock.elapsedRealtime() + 30000; inFlight = true;
        final long requestGeneration = generation; final String credential = token;
        okhttp3.Request request = new okhttp3.Request.Builder().url(RebekkaServices.ORIGIN + "/api/app/announcements")
                .header("Authorization", "Bearer " + credential).header("Cache-Control", "no-store")
                .header("Accept", "application/json").build();
        CLIENT.newCall(request).enqueue(new okhttp3.Callback() {
            @Override public void onFailure(okhttp3.Call call, IOException error) { done(null, false); }
            @Override public void onResponse(okhttp3.Call call, okhttp3.Response response) {
                ArrayList<Notice> notices = null; boolean rejected = response.code() == 401;
                try (okhttp3.Response value = response) {
                    if (!value.isSuccessful() || value.body() == null || value.body().contentLength() > 2 * 1024 * 1024) throw new IOException();
                    try (InputStream input = value.body().byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                        byte[] buffer = new byte[4096]; int count;
                        while ((count = input.read(buffer)) != -1) {
                            if (output.size() + count > 2 * 1024 * 1024) throw new IOException(); output.write(buffer, 0, count);
                        }
                        JSONObject parsed = new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
                        JSONArray values = parsed.getJSONArray("announcements");
                        if (values.length() > 100) throw new IOException(); notices = new ArrayList<>();
                        for (int i = 0; i < values.length(); i++) notices.add(new Notice(values.getJSONObject(i), credential));
                    }
                } catch (Exception ignored) { notices = null; }
                done(notices, rejected);
            }
            private void done(ArrayList<Notice> notices, boolean rejected) {
                AndroidUtilities.runOnUIThread(() -> {
                    inFlight = false; if (generation != requestGeneration) return;
                    if (rejected) { onAccessChanged(null, 0); RebekkaAutomaticServices.rejectBadgeToken(); return; }
                    if (notices != null) {
                        LinkedHashSet<String> read = seen(); pending.clear();
                        for (Notice notice : notices) if (!read.contains(notice.id)) pending.add(notice);
                        present();
                    }
                });
            }
        });
    }
    private static void present() {
        pending.removeIf(Notice::expired);
        Activity owner = activity.get();
        if (owner == null || owner.isFinishing() || owner.isDestroyed() || ApplicationLoader.mainInterfacePaused
                || !owner.hasWindowFocus() || SharedConfig.appLocked || SharedConfig.isWaitingForPasscodeEnter
                || VoIPService.getSharedInstance() != null || VoIPFragment.getInstance() != null
                || RebekkaMessageSheet.isAnyShowing() || pending.isEmpty() || token == null
                || SystemClock.elapsedRealtime() >= expiresAt || SystemClock.elapsedRealtime() < presentAfter
                || !(owner instanceof LaunchActivity) || !((LaunchActivity) owner).canShowRebekkaUpdatePrompt()) return;
        Notice notice = pending.get(0);
        try {
            RebekkaMessageSheet screen = new RebekkaMessageSheet(owner, notice.title, notice.body, notice.media,
                    null, null, null, null);
            screen.setOnDismissListener((Runnable) () -> {
                presentAfter = SystemClock.elapsedRealtime() + 1500;
            });
            sheet = new WeakReference<>(screen); screen.show();
            if (screen.isShowing()) {
                remember(notice.id);
                pending.removeIf(value -> value.id.equals(notice.id));
                acknowledge(notice.id);
            }
        } catch (Exception ignored) { presentAfter = SystemClock.elapsedRealtime() + 30000; }
    }

    private static void acknowledge(String id) {
        if (token == null || SystemClock.elapsedRealtime() >= expiresAt) return;
        okhttp3.Request request = new okhttp3.Request.Builder()
                .url(RebekkaServices.ORIGIN + "/api/app/announcements/" + id + "/seen")
                .header("Authorization", "Bearer " + token).header("Cache-Control", "no-store")
                .post(okhttp3.RequestBody.create(okhttp3.MediaType.get("application/json"), "{}")).build();
        CLIENT.newCall(request).enqueue(new okhttp3.Callback() {
            public void onFailure(okhttp3.Call call, IOException error) { }
            public void onResponse(okhttp3.Call call, okhttp3.Response response) { response.close(); }
        });
    }
}
