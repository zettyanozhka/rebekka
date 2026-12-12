package org.telegram.messenger;

import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.SystemClock;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.rebekka.RebekkaSharedProfilePolicy;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Shared presentation only: no TL objects, Telegram requests or contact lists are changed.
 * An automatic app capability can read and publish Rebekka decoration only. The current
 * Telegram account selects the ID locally; the server deliberately does NOT verify ownership.
 * Read data is memory-only; normalized banner copies use this app's bounded cache directory.
 */
public final class RebekkaSharedProfiles {
    private static final int MAX_USERS = 256, MAX_FILES = 16;
    private static final long FRESH_MS = 15000;
    private static final String PATH = "/api/app/shared-profiles/";
    private static final okhttp3.MediaType JSON = okhttp3.MediaType.get("application/json; charset=utf-8");
    private static final okhttp3.OkHttpClient CLIENT = new okhttp3.OkHttpClient.Builder()
            .proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build();
    private static final okhttp3.OkHttpClient MEDIA_CLIENT = CLIENT.newBuilder()
            .readTimeout(25, TimeUnit.SECONDS).writeTimeout(25, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS).build();
    private static final WeakHashMap<View, Binding> VIEWS = new WeakHashMap<>();
    private static final LinkedHashMap<Long, Entry> USERS = new LinkedHashMap<>(32, .75f, true);
    private static final LinkedHashMap<String, File> FILES = new LinkedHashMap<>(16, .75f, true);
    private static final HashMap<String, okhttp3.Call> MEDIA_CALLS = new HashMap<>();
    private static final HashMap<Integer, okhttp3.Call> WRITES = new HashMap<>();
    private static final HashMap<Integer, okhttp3.Call> BANNER_WRITES = new HashMap<>();
    private static final HashMap<Integer, Completion> BANNER_COMPLETIONS = new HashMap<>();
    private static final LinkedHashSet<Integer> DIRTY_SETTINGS = new LinkedHashSet<>();
    private static final HashMap<Integer, Long> ACCOUNT_EPOCHS = new HashMap<>();
    private static final HashMap<Integer, Long> ACCOUNT_OWNERS = new HashMap<>();
    private static long writeGeneration;
    private static final HashMap<Integer, Completion> WRITE_AGAIN = new HashMap<>();
    private static final HashMap<Integer, Runnable> SYNC = new HashMap<>();
    private static final ThreadPoolExecutor MEDIA_IO = new ThreadPoolExecutor(1, 1, 30,
            TimeUnit.SECONDS, new ArrayBlockingQueue<>(16));
    private static boolean started;
    private static volatile long generation;
    private static long serial, nextRequest;
    private static okhttp3.Call batch;
    private static boolean lastReadable;

    public interface Refresh { void refresh(View view); }
    public interface Completion { void complete(String error); }
    private static final class Binding {
        final LinkedHashSet<Long> ids = new LinkedHashSet<>();
        Refresh refresh;
    }
    public static final class Settings {
        public final boolean premium, builtinStar;
        public final long statusDocumentId, namePattern, profilePattern;
        public final int statusUntil, nameColor, profileColor;
        private Settings(JSONObject value) throws Exception {
            if (!(value.get("local_premium") instanceof Boolean) || !(value.get("status_builtin_star") instanceof Boolean))
                throw new IOException("Invalid flags");
            premium = value.getBoolean("local_premium"); builtinStar = value.getBoolean("status_builtin_star");
            statusDocumentId = integer(value, "status_document_id");
            long until = integer(value, "status_until"), nc = integer(value, "name_color"), pc = integer(value, "profile_color");
            namePattern = integer(value, "background_emoji_id"); profilePattern = integer(value, "profile_background_emoji_id");
            if (!RebekkaSharedProfilePolicy.validStatus(statusDocumentId, until)
                    || !RebekkaSharedProfilePolicy.validColor(nc) || !RebekkaSharedProfilePolicy.validColor(pc)
                    || namePattern < 0 || profilePattern < 0) throw new IOException("Invalid appearance");
            statusUntil = (int) until; nameColor = (int) nc; profileColor = (int) pc;
        }
    }
    private static final class Media {
        final long owner, size;
        final String id, path, mime, sha;
        Media(long owner, JSONObject value) throws Exception {
            this.owner = owner; id = value.getString("id"); path = value.getString("url");
            mime = value.getString("mime"); sha = value.getString("sha256"); size = integer(value, "size_bytes");
            if (!RebekkaSharedProfilePolicy.validMedia(owner, id, path, mime, size, sha)) throw new IOException("Invalid banner");
        }
    }
    private static final class Entry {
        final Settings settings;
        final Media banner;
        final String revision;
        long checked;
        Entry(long owner, JSONObject value) throws Exception {
            if (value == null) { settings = null; banner = null; revision = "absent"; }
            else {
                if (!Long.toString(owner).equals(value.getString("telegram_id"))) throw new IOException("Wrong profile");
                settings = new Settings(value.getJSONObject("settings"));
                banner = value.isNull("banner") ? null : new Media(owner, value.getJSONObject("banner"));
                revision = value.getJSONObject("settings").toString() + ":" + (banner == null ? "" : banner.sha);
            }
        }
    }
    private RebekkaSharedProfiles() { }

    private static long integer(JSONObject value, String key) throws Exception {
        Object n = value.get(key);
        if (!(n instanceof Integer || n instanceof Long)) throw new IOException("Invalid integer");
        return ((Number) n).longValue();
    }
    private static long owner(int account) {
        if (!org.telegram.messenger.RebekkaAccountRegistry.contains(account)) return 0;
        UserConfig config = UserConfig.getInstance(account);
        return config.isClientActivated() ? config.getClientUserId() : 0;
    }
    public static boolean own(long id) {
        if (id <= 0) return false;
        for (int i : org.telegram.messenger.RebekkaAccountRegistry.iterationSlots()) if (owner(i) == id) return true;
        return false;
    }
    private static boolean readable() {
        return !ApplicationLoader.mainInterfacePaused && RebekkaServices.isBadgeDisplayEnabled()
                && RebekkaServices.isBadgeAccessReady();
    }
    /** No bot, Login session or manual key. Never enables telemetry or bypasses acceptance. */
    public static boolean canPublish(int account) {
        if (owner(account) <= 0 || !RebekkaAutomaticServices.hasAcceptedPrivacy()) return false;
        RebekkaAutomaticServices.ensureAccess();
        return RebekkaAutomaticServices.badgeToken() != null;
    }
    private static void start() {
        if (started) return;
        started = true;
        AndroidUtilities.runOnUIThread(TICK, 300);
    }
    public static void watch(View view, long id, Refresh refresh) {
        if (view == null) return;
        start();
        if (id <= 0) { VIEWS.remove(view); return; }
        Binding b = VIEWS.get(view);
        if (b == null) { b = new Binding(); VIEWS.put(view, b); }
        b.ids.clear(); b.ids.add(id); b.refresh = refresh;
    }
    public static void watchAdditional(View view, long id) {
        Binding b = VIEWS.get(view);
        if (b != null && id > 0 && b.ids.size() < 8) b.ids.add(id);
    }
    public static void unwatch(View view) { if (view != null) VIEWS.remove(view); }
    private static ArrayList<Long> visible() {
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        for (Map.Entry<View, Binding> item : VIEWS.entrySet()) {
            View v = item.getKey();
            if (v != null && v.isAttachedToWindow() && v.isShown() && v.getWindowVisibility() == View.VISIBLE) ids.addAll(item.getValue().ids);
            if (ids.size() >= MAX_USERS) break;
        }
        ArrayList<Long> list = new ArrayList<>(ids);
        if (list.size() > MAX_USERS) list.subList(MAX_USERS, list.size()).clear();
        Collections.sort(list, (a, b) -> Long.compare(USERS.containsKey(a) ? USERS.get(a).checked : 0,
                USERS.containsKey(b) ? USERS.get(b).checked : 0));
        return list;
    }
    public static Settings settings(long id) {
        if (!RebekkaServices.isBadgeDisplayEnabled()) return null;
        Entry e = USERS.get(id);
        return e == null ? null : e.settings;
    }
    public static File banner(long id) {
        if (!RebekkaServices.isBadgeDisplayEnabled()) return null;
        Entry e = USERS.get(id);
        if (e == null || e.banner == null) return null;
        File file = FILES.get(e.banner.sha);
        return file != null && file.isFile() ? file : null;
    }
    public static void invalidate() {
        serial++;
        for (Entry e : USERS.values()) e.checked = 0;
        nextRequest = Math.min(nextRequest, SystemClock.elapsedRealtime() + 2500);
        start();
    }
    /** Credential/consent/account changes invalidate late callbacks and all visible metadata. */
    public static void onReadAccessChanged() {
        generation++; serial++;
        ArrayList<Completion> interrupted = new ArrayList<>();
        if (!RebekkaAutomaticServices.hasAcceptedPrivacy()) {
            writeGeneration++;
            for (okhttp3.Call c : WRITES.values()) c.cancel();
            for (okhttp3.Call c : BANNER_WRITES.values()) c.cancel();
            interrupted.addAll(BANNER_COMPLETIONS.values());
            BANNER_COMPLETIONS.clear();
            WRITES.clear(); BANNER_WRITES.clear(); WRITE_AGAIN.clear();
            for (Runnable task : SYNC.values()) AndroidUtilities.cancelRunOnUIThread(task);
            SYNC.clear();
        }
        if (batch != null) batch.cancel();
        batch = null;
        for (okhttp3.Call c : MEDIA_CALLS.values()) c.cancel();
        MEDIA_CALLS.clear();
        USERS.clear();
        nextRequest = 0;
        notifyChanged(0);
        for (Completion callback : interrupted) callback.complete("Подключение Rebekka обновилось. Баннер сохранён; повтори публикацию.");
        if (RebekkaAutomaticServices.hasAcceptedPrivacy())
            for (int a : org.telegram.messenger.RebekkaAccountRegistry.iterationSlots())
                if (owner(a) > 0 && (DIRTY_SETTINGS.contains(a) || RebekkaFeatures.localPremium())) schedulePublish(a);
    }
    private static final Runnable TICK = new Runnable() {
        @Override public void run() {
            AndroidUtilities.cancelRunOnUIThread(this);
            AndroidUtilities.runOnUIThread(this, 1000);
            boolean ready = readable();
            if (!ready) {
                if (lastReadable) {
                    generation++;
                    if (batch != null) batch.cancel();
                    batch = null;
                    for (okhttp3.Call c : MEDIA_CALLS.values()) c.cancel();
                    MEDIA_CALLS.clear();
                }
                lastReadable = false;
                return;
            }
            lastReadable = true;
            long now = SystemClock.elapsedRealtime();
            if (batch != null || now < nextRequest) return;
            ArrayList<Long> ids = visible();
            if (ids.isEmpty()) return;
            Entry oldest = USERS.get(ids.get(0));
            if (oldest != null && oldest.checked > 0 && now - oldest.checked < FRESH_MS) return;
            request(new ArrayList<>(ids.subList(0, Math.min(64, ids.size()))));
        }
    };
    private static void request(ArrayList<Long> ids) {
        final long gen = generation, requestedSerial = serial;
        nextRequest = SystemClock.elapsedRealtime() + 2500;
        try {
            JSONArray array = new JSONArray();
            for (long id : ids) array.put(Long.toString(id));
            batch = jsonRequest("POST", PATH + "batch", RebekkaServices.sharedProfileReadBearer(),
                    new JSONObject().put("telegram_ids", array), (data, error, status) -> {
                if (gen != generation || !readable()) return;
                batch = null;
                if (status == 401) RebekkaAutomaticServices.rejectBadgeToken();
                if (error != null || data == null || requestedSerial != serial) {
                    nextRequest = SystemClock.elapsedRealtime() + (error == null ? 2500 : 15000); return;
                }
                try {
                    JSONObject profiles = data.getJSONObject("profiles");
                    LinkedHashMap<Long, Entry> fresh = new LinkedHashMap<>();
                    for (long id : ids) {
                        String key = Long.toString(id);
                        if (!profiles.has(key)) throw new IOException("Incomplete response");
                        fresh.put(id, new Entry(id, profiles.isNull(key) ? null : profiles.getJSONObject(key)));
                    }
                    for (Map.Entry<Long, Entry> item : fresh.entrySet()) {
                        Entry e = item.getValue(); e.checked = SystemClock.elapsedRealtime();
                        Entry previous = USERS.put(item.getKey(), e);
                        if (previous == null || !previous.revision.equals(e.revision)) notifyChanged(item.getKey());
                        if (e.banner != null) loadBanner(e.banner, gen);
                    }
                    while (USERS.size() > MAX_USERS) USERS.remove(USERS.keySet().iterator().next());
                } catch (Exception ignored) { nextRequest = SystemClock.elapsedRealtime() + 15000; }
            });
        } catch (Exception ignored) { nextRequest = SystemClock.elapsedRealtime() + 15000; }
    }
    private interface JsonCallback { void complete(JSONObject result, String error, int status); }
    private static okhttp3.Call jsonRequest(String method, String path, String token, JSONObject body, JsonCallback callback) throws Exception {
        if (token == null || token.length() > 8192 || !token.matches("[A-Za-z0-9._~-]+")) throw new IOException("Access unavailable");
        okhttp3.RequestBody requestBody = body == null ? null : okhttp3.RequestBody.create(JSON, body.toString());
        if ("POST".equals(method) || "PUT".equals(method)) if (requestBody == null) requestBody = okhttp3.RequestBody.create(JSON, "{}");
        okhttp3.Request request = new okhttp3.Request.Builder().url(RebekkaServices.ORIGIN + path)
                .header("Authorization", "Bearer " + token).header("Cache-Control", "no-store")
                .method(method, requestBody).build();
        okhttp3.Call call = CLIENT.newCall(request);
        call.enqueue(new okhttp3.Callback() {
            @Override public void onFailure(okhttp3.Call call, IOException e) { finish(null, "Нет связи с Rebekka. Изменения не опубликованы.", 0); }
            @Override public void onResponse(okhttp3.Call call, okhttp3.Response response) {
                JSONObject result = null; String error = null; int status = response.code();
                try (okhttp3.Response r = response) {
                    if (!r.isSuccessful()) throw new IOException(r.code() == 401 || r.code() == 403
                            ? "Автоматическое подключение Rebekka обновляется. Повтори через несколько секунд."
                            : "Сервис временно недоступен. Изменения не опубликованы.");
                    if (r.body() == null) throw new IOException("Пустой ответ сервиса");
                    result = new JSONObject(new String(read(r.body().byteStream(), 524288), StandardCharsets.UTF_8));
                } catch (Exception ex) { error = ex.getMessage() == null ? "Ответ сервиса не принят" : ex.getMessage(); }
                finish(result, error, status);
            }
            private void finish(JSONObject result, String error, int status) { AndroidUtilities.runOnUIThread(() -> callback.complete(result, error, status)); }
        });
        return call;
    }
    private static byte[] read(InputStream stream, int limit) throws IOException {
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int count;
            while ((count = in.read(buffer)) != -1) {
                if (out.size() + count > limit) throw new IOException("Response exceeds limit");
                out.write(buffer, 0, count);
            }
            return out.toByteArray();
        }
    }
    private static File directory() throws IOException {
        File dir = new File(ApplicationLoader.applicationContext.getCacheDir(), "rebekka-shared-banners-v1");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cache unavailable");
        return dir;
    }
    private static void loadBanner(Media media, long gen) {
        if (FILES.containsKey(media.sha) || MEDIA_CALLS.containsKey(media.sha) || MEDIA_CALLS.size() >= MAX_FILES) return;
        try {
            // Automatic presentation capability; never attach Telegram credentials.
            okhttp3.Call call = MEDIA_CLIENT.newCall(new okhttp3.Request.Builder().url(RebekkaServices.ORIGIN + media.path)
                    .header("Authorization", "Bearer " + RebekkaServices.sharedProfileReadBearer())
                    .header("Cache-Control", "no-store").build());
            MEDIA_CALLS.put(media.sha, call);
            MEDIA_IO.execute(() -> {
                File output = null; boolean accepted = false;
                try (okhttp3.Response response = call.execute()) {
                    if (!response.isSuccessful() || response.body() == null || gen != generation || !readable()) return;
                    byte[] bytes = read(response.body().byteStream(), RebekkaSharedProfilePolicy.MAX_MEDIA_BYTES);
                    if (bytes.length != media.size) return;
                    byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
                    StringBuilder hex = new StringBuilder();
                    for (byte b : digest) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
                    if (!media.sha.equals(hex.toString())) return;
                    String suffix = "video/mp4".equals(media.mime) ? ".mp4" : ".jpg";
                    // A stale generation can remove only its own file, never a newer decoder's copy.
                    output = new File(directory(), media.sha + "-" + java.util.UUID.randomUUID() + suffix);
                    try (FileOutputStream out = new FileOutputStream(output)) { out.write(bytes); }
                    if (!safeDimensions(output, suffix)) return;
                    accepted = true;
                } catch (Exception ignored) { }
                finally {
                    final File file = output; final boolean success = accepted;
                    AndroidUtilities.runOnUIThread(() -> {
                        if (gen != generation) { if (file != null) file.delete(); return; }
                        MEDIA_CALLS.remove(media.sha);
                        if (!success || !readable()) { if (file != null) file.delete(); return; }
                        FILES.put(media.sha, file);
                        // Decoder instances are per-view. Keep active profiles pinned while trimming
                        // inactive private copies; a paused profile resolves the current cache on resume.
                        while (FILES.size() > MAX_FILES) FILES.remove(FILES.keySet().iterator().next());
                        trimFiles();
                        Entry current = USERS.get(media.owner);
                        if (current != null && current.banner != null && current.banner.sha.equals(media.sha)) notifyChanged(media.owner);
                    });
                }
            });
        } catch (Exception ignored) { MEDIA_CALLS.remove(media.sha); }
    }
    private static boolean safeDimensions(File file, String suffix) {
        if (".mp4".equals(suffix)) {
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(file.getPath());
                int width = Integer.parseInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                int height = Integer.parseInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                long duration = Long.parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                return width > 0 && height > 0 && width <= 1920 && height <= 1920
                        && (long) width * height <= 2073600 && duration > 0 && duration <= 6100;
            } catch (Exception ignored) { return false; }
            finally { try { retriever.release(); } catch (Exception ignored) { } }
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), bounds);
        return bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth <= 2560 && bounds.outHeight <= 1440;
    }
    private static void trimFiles() {
        try {
            File[] list = directory().listFiles();
            if (list == null || list.length <= MAX_FILES * 2) return;
            java.util.Arrays.sort(list, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            LinkedHashSet<String> visibleMedia = new LinkedHashSet<>();
            for (long id : visible()) {
                Entry e = USERS.get(id);
                if (e != null && e.banner != null) visibleMedia.add(e.banner.sha);
            }
            int count = list.length;
            for (File file : list) {
                if (count <= MAX_FILES * 2) break;
                String name = file.getName();
                if (name.matches("[a-f0-9]{64}-[a-f0-9-]{36}\\.(jpg|mp4)") && !FILES.containsValue(file)
                        && !visibleMedia.contains(name.substring(0, 64))
                        && !MEDIA_CALLS.containsKey(name.substring(0, 64)) && file.delete()) count--;
            }
        } catch (Exception ignored) { }
    }
    private static void notifyChanged(long id) {
        RebekkaBadges.onSharedProfilesChanged(id);
        ArrayList<View> targets = new ArrayList<>();
        for (Map.Entry<View, Binding> item : VIEWS.entrySet()) if (item.getKey() != null && (id == 0 || item.getValue().ids.contains(id))) targets.add(item.getKey());
        for (View view : targets) { Binding b = VIEWS.get(view); if (b != null && b.refresh != null) b.refresh.refresh(view); }
        for (int a : org.telegram.messenger.RebekkaAccountRegistry.iterationSlots()) if (owner(a) > 0) {
            NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.updateInterfaces,
                    MessagesController.UPDATE_MASK_NAME | MessagesController.UPDATE_MASK_AVATAR | MessagesController.UPDATE_MASK_EMOJI_STATUS);
        }
    }

    public static void onIdentityChanged(int account) {
        ACCOUNT_EPOCHS.put(account, accountEpoch(account) + 1);
        Runnable pending = SYNC.remove(account);
        if (pending != null) AndroidUtilities.cancelRunOnUIThread(pending);
        okhttp3.Call write = WRITES.remove(account);
        if (write != null) write.cancel();
        okhttp3.Call banner = BANNER_WRITES.remove(account);
        if (banner != null) banner.cancel();
        Completion interrupted = BANNER_COMPLETIONS.remove(account);
        if (interrupted != null) interrupted.complete("Аккаунт изменился. Баннер не опубликован.");
        WRITE_AGAIN.remove(account);
        DIRTY_SETTINGS.remove(account);
        invalidate();
        if (owner(account) > 0 && RebekkaFeatures.localPremium()) schedulePublish(account);
    }
    public static void onLoginChanged(int account) { onIdentityChanged(account); }
    /** Normal Telegram account membership is independent of the retired Login flow. */
    public static void onOwnAccountsChanged() {
        for (int account : org.telegram.messenger.RebekkaAccountRegistry.iterationSlots()) {
            if (!UserConfig.getInstance(account).isConfigLoaded()) continue;
            long current = owner(account);
            Long previous = ACCOUNT_OWNERS.put(account, current);
            if ((previous == null && current > 0) || (previous != null && previous != current))
                onIdentityChanged(account);
        }
    }
    private static long accountEpoch(int account) {
        Long value = ACCOUNT_EPOCHS.get(account);
        return value == null ? 0 : value;
    }
    private static boolean writeCurrent(int account, long capturedOwner, long gen, long epoch) {
        return gen == writeGeneration && epoch == accountEpoch(account)
                && owner(account) == capturedOwner && RebekkaAutomaticServices.hasAcceptedPrivacy();
    }
    public static void schedulePublish(int account) {
        schedulePublishAfter(account, 600);
    }
    private static void schedulePublishAfter(int account, long delay) {
        if (owner(account) <= 0 || !RebekkaAutomaticServices.hasAcceptedPrivacy()) return;
        DIRTY_SETTINGS.add(account);
        Runnable previous = SYNC.remove(account);
        if (previous != null) AndroidUtilities.cancelRunOnUIThread(previous);
        final long capturedOwner = owner(account);
        Runnable task = () -> {
            SYNC.remove(account);
            if (owner(account) == capturedOwner) publishSettings(account, null);
        };
        SYNC.put(account, task);
        AndroidUtilities.runOnUIThread(task, delay);
    }
    public static void publishSettings(int account, Completion callback) {
        final long capturedOwner = owner(account);
        final String token = RebekkaAutomaticServices.badgeToken();
        final long gen = writeGeneration, epoch = accountEpoch(account);
        if (!RebekkaAutomaticServices.hasAcceptedPrivacy() || !RebekkaSharedProfilePolicy.mayWrite(capturedOwner, owner(account), token)) {
            RebekkaAutomaticServices.ensureAccess();
            if (!ApplicationLoader.mainInterfacePaused) schedulePublishAfter(account, 5000);
            if (callback != null) callback.complete("Подключение Rebekka обновляется. Изменения сохранены локально и отправятся автоматически."); return;
        }
        // A client cancellation cannot retract a PUT already accepted by the server. Keep writes
        // ordered, coalescing rapid picker changes, so an older request cannot finish last.
        if (WRITES.containsKey(account)) {
            if (callback != null || !WRITE_AGAIN.containsKey(account)) WRITE_AGAIN.put(account, callback);
            return;
        }
        try {
            WRITES.put(account, jsonRequest("PUT", PATH + capturedOwner, token,
                    RebekkaLocalPremium.sharedSettings(account), (result, error, status) -> {
                if (!writeCurrent(account, capturedOwner, gen, epoch)) return;
                WRITES.remove(account);
                if (status == 401) RebekkaAutomaticServices.rejectBadgeToken();
                if (error == null) { DIRTY_SETTINGS.remove(account); invalidate(); }
                else if ((status == 0 || status == 401 || status == 429 || status >= 500) && !ApplicationLoader.mainInterfacePaused)
                    schedulePublishAfter(account, 15000);
                if (callback != null) callback.complete(error);
                if (WRITE_AGAIN.containsKey(account)) {
                    Completion followUp = WRITE_AGAIN.remove(account);
                    publishSettings(account, followUp);
                }
            }));
        } catch (Exception ignored) { WRITES.remove(account); if (callback != null) callback.complete("Изменения сохранены локально, но не опубликованы"); }
    }
    public static void publishBanner(int account, File file, boolean remove, Completion callback) {
        final long capturedOwner = owner(account);
        if (callback == null) return;
        if (capturedOwner <= 0 || !RebekkaAutomaticServices.hasAcceptedPrivacy()) {
            callback.complete("Открой аккаунт Rebekka и прими условия сервиса. Дополнительный вход не нужен."); return;
        }
        // First launch may still be bootstrapping. Wait in a bounded, foreground-only
        // loop instead of asking the user for another account/login/code.
        final long deadline = SystemClock.elapsedRealtime() + 15000;
        Runnable ready = new Runnable() {
            @Override public void run() {
                if (owner(account) != capturedOwner || !RebekkaAutomaticServices.hasAcceptedPrivacy()) {
                    callback.complete("Аккаунт изменился. Баннер не опубликован."); return;
                }
                if (ApplicationLoader.mainInterfacePaused || SystemClock.elapsedRealtime() >= deadline) {
                    callback.complete("Нет подключения к Rebekka. Баннер сохранён на устройстве; нажми «Опубликовать» для повтора."); return;
                }
                if (canPublish(account)) { publishBannerReady(account, file, remove, callback); return; }
                AndroidUtilities.runOnUIThread(this, 1000);
            }
        };
        ready.run();
    }
    private static void publishBannerReady(int account, File file, boolean remove, Completion callback) {
        final long capturedOwner = owner(account), gen = writeGeneration, epoch = accountEpoch(account);
        final String token = RebekkaAutomaticServices.badgeToken();
        if (!RebekkaAutomaticServices.hasAcceptedPrivacy() || !RebekkaSharedProfilePolicy.mayWrite(capturedOwner, owner(account), token)) {
            callback.complete("Подключение Rebekka обновляется. Повтори через несколько секунд."); return;
        }
        if (BANNER_WRITES.containsKey(account)) { callback.complete("Дождись завершения публикации баннера"); return; }
        BANNER_COMPLETIONS.put(account, callback);
        try {
            if (remove) {
                BANNER_WRITES.put(account, jsonRequest("DELETE", PATH + capturedOwner + "/banner", token, null, (result, error, status) -> {
                    if (!writeCurrent(account, capturedOwner, gen, epoch)) return;
                    BANNER_WRITES.remove(account);
                    BANNER_COMPLETIONS.remove(account);
                    if (status == 401) RebekkaAutomaticServices.rejectBadgeToken();
                    if (error == null) invalidate(); callback.complete(error);
                }));
                return;
            }
            if (file == null || !file.isFile() || file.length() < 1 || file.length() > RebekkaSharedProfilePolicy.MAX_MEDIA_BYTES
                    || !file.getName().matches("[a-f0-9-]{36}\\.(jpg|mp4)")) throw new IOException("Invalid local banner");
            String mime = file.getName().endsWith(".mp4") ? "video/mp4" : "image/jpeg";
            okhttp3.RequestBody body = new okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
                    .addFormDataPart("media", mime.equals("video/mp4") ? "banner.mp4" : "banner.jpg",
                            okhttp3.RequestBody.create(okhttp3.MediaType.get(mime), file)).build();
            okhttp3.Call call = MEDIA_CLIENT.newCall(new okhttp3.Request.Builder().url(RebekkaServices.ORIGIN + PATH + capturedOwner + "/banner")
                    .header("Authorization", "Bearer " + token).header("Cache-Control", "no-store").post(body).build());
            BANNER_WRITES.put(account, call);
            call.enqueue(new okhttp3.Callback() {
                @Override public void onFailure(okhttp3.Call call, IOException ex) { finish("Баннер сохранён на устройстве, но не опубликован. Попробуй ещё раз.", 0); }
                @Override public void onResponse(okhttp3.Call call, okhttp3.Response response) {
                    try (okhttp3.Response r = response) { finish(r.isSuccessful() ? null : "Не удалось опубликовать баннер. Проверь сеть и повтори.", r.code()); }
                }
                private void finish(String error, int status) { AndroidUtilities.runOnUIThread(() -> {
                    if (!writeCurrent(account, capturedOwner, gen, epoch)) return;
                    BANNER_WRITES.remove(account);
                    BANNER_COMPLETIONS.remove(account);
                    if (status == 401) RebekkaAutomaticServices.rejectBadgeToken();
                    if (error == null) invalidate(); callback.complete(error);
                }); }
            });
        } catch (Exception ignored) { BANNER_WRITES.remove(account); BANNER_COMPLETIONS.remove(account); callback.complete("Не удалось опубликовать баннер; локальный файл не изменён"); }
    }
}
