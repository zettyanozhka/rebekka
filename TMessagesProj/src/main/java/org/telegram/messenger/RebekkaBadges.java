package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.ReplacementSpan;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Collections;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Shared, memory-only automatic badges. Never alters Telegram names.
 * Only IDs currently rendered in the foreground are requested, not the contact list.
 * A foreground-only authenticated long poll invalidates visible peers after an admin change.
 * Old servers fall back to bounded per-peer refresh; background cancels active requests.
 */
public final class RebekkaBadges {
    private static final int MAX_USERS = 256;
    private static final int MAX_IMAGES = 48;
    private static final int MAX_BADGES = 3;
    private static final long REFRESH_MS = 5000;
    private static final WeakHashMap<View, Binding> VIEWS = new WeakHashMap<>();
    private static final LinkedHashMap<Long, Entry> USERS = new LinkedHashMap<>(32, .75f, true);
    private static final LinkedHashMap<String, Bitmap> IMAGES = new LinkedHashMap<>(16, .75f, true);
    private static final ExecutorService IMAGE_IO = Executors.newSingleThreadExecutor();
    private static final HashMap<String, Boolean> IMAGE_PENDING = new HashMap<>();
    private static boolean started, requestPending;
    private static volatile long generation;
    private static long refreshSerial;
    private static boolean foreground, wantRefresh = true;
    private static boolean rejectedCredential;
    private static String cursor = "", visibleKey = "";
    private static long nextBatch, nextChanges, fallbackUntil;
    private static long retryDelay = 1000;
    private static okhttp3.Call changesCall, batchCall;
    private static SharedPreferences preferences;

    public interface Refresh { void refresh(View view); }
    private static final class Binding {
        final LinkedHashSet<Long> userIds = new LinkedHashSet<>();
        Refresh refresh;
        Binding(long id, Refresh callback) { userIds.add(id); refresh = callback; }
    }
    private static final class Badge {
        final String path, label, description;
        Badge(String path, String label, String description) {
            this.path = path; this.label = label; this.description = description;
        }
    }
    private static final class Entry {
        final ArrayList<Badge> badges = new ArrayList<>();
        long checked;
        String revision = "";
    }

    private RebekkaBadges() { }

    private static final SharedPreferences.OnSharedPreferenceChangeListener CONSENT = (prefs, key) -> {
        if ("consent".equals(key) || "credential".equals(key) || "badge_display_consent_v1".equals(key)) {
            AndroidUtilities.runOnUIThread(() -> {
                RebekkaSharedProfiles.onReadAccessChanged();
                stopRequests();
                foreground = false;
                cursor = visibleKey = "";
                fallbackUntil = 0;
                rejectedCredential = false;
                USERS.clear();
                IMAGES.clear();
                IMAGE_PENDING.clear();
                notifyViews(0);
                refreshVisible();
            });
        }
    };

    private static void start() {
        if (started) return;
        started = true;
        preferences = ApplicationLoader.applicationContext.getSharedPreferences("rebekka_services_v1", Context.MODE_PRIVATE);
        preferences.registerOnSharedPreferenceChangeListener(CONSENT);
        AndroidUtilities.runOnUIThread(TICK, 1000);
    }

    /** Callback must not capture its view: the registry deliberately keeps only weak keys. */
    public static void watch(View view, long userId, Refresh refresh) {
        if (view == null) return;
        RebekkaSharedProfiles.watch(view, userId, null);
        start();
        if (userId <= 0) { VIEWS.remove(view); return; }
        Binding binding = VIEWS.get(view);
        if (binding == null) VIEWS.put(view, new Binding(userId, refresh));
        else { binding.userIds.clear(); binding.userIds.add(userId); binding.refresh = refresh; }
    }

    /** Additional visible reply/forward author in a canvas-based message cell. */
    public static void watchAdditional(View view, long userId) {
        if (view == null || userId <= 0) return;
        RebekkaSharedProfiles.watchAdditional(view, userId);
        Binding binding = VIEWS.get(view);
        if (binding != null && binding.userIds.size() < 8) binding.userIds.add(userId);
    }

    public static void refreshVisible() {
        for (Entry entry : USERS.values()) entry.checked = 0;
        wantRefresh = true;
        refreshSerial++;
        AndroidUtilities.cancelRunOnUIThread(TICK);
        AndroidUtilities.runOnUIThread(TICK);
    }

    /** A renewed automatic capability resumes rejected polls without wiping working badge images. */
    public static void onAutomaticAccessChanged() {
        RebekkaSharedProfiles.onReadAccessChanged();
        stopRequests();
        foreground = false;
        cursor = visibleKey = "";
        rejectedCredential = false;
        fallbackUntil = 0;
        nextBatch = nextChanges = 0;
        refreshVisible();
    }

    private static final Runnable TICK = new Runnable() {
        @Override public void run() {
            AndroidUtilities.cancelRunOnUIThread(this);
            AndroidUtilities.runOnUIThread(this, 1000);
            ArrayList<Long> visible = visibleUsers();
            if (ApplicationLoader.mainInterfacePaused || !RebekkaServices.isBadgeDisplayEnabled()
                    || !RebekkaServices.isBadgeAccessReady() || rejectedCredential || visible.isEmpty()) {
                if (foreground) { stopRequests(); foreground = false; }
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (!foreground) {
                foreground = true;
                cursor = visibleKey = "";
                nextBatch = nextChanges = 0;
                wantRefresh = true;
            }
            String key = visible.toString();
            if (!key.equals(visibleKey)) { visibleKey = key; wantRefresh = true; refreshSerial++; }
            if (now < fallbackUntil) { legacyTick(visible, now); return; }
            if (changesCall == null && now >= nextChanges) startChanges();
            if (wantRefresh && !requestPending && now >= nextBatch) startBatch(visible, now);
        }
    };

    private static ArrayList<Long> visibleUsers() {
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        for (Map.Entry<View, Binding> item : VIEWS.entrySet()) {
            View view = item.getKey();
            if (view != null && view.isAttachedToWindow() && view.isShown() && view.getWindowVisibility() == View.VISIBLE) {
                ids.addAll(item.getValue().userIds);
                if (ids.size() >= MAX_USERS) break;
            }
        }
        ArrayList<Long> result = new ArrayList<>(ids);
        Collections.sort(result);
        if (result.size() > MAX_USERS) result.subList(MAX_USERS, result.size()).clear();
        return result;
    }

    private static void stopRequests() {
        generation++;
        if (changesCall != null) changesCall.cancel();
        if (batchCall != null) batchCall.cancel();
        changesCall = batchCall = null;
        requestPending = false;
        IMAGE_PENDING.clear();
    }

    /** OS pause can precede the next one-second tick. Guard every late HTTP callback too. */
    private static boolean acceptCallback(long requestGeneration) {
        if (requestGeneration != generation) return false;
        if (!foreground || ApplicationLoader.mainInterfacePaused || !RebekkaServices.isBadgeDisplayEnabled()
                || rejectedCredential || visibleUsers().isEmpty()) {
            stopRequests();
            foreground = false;
            return false;
        }
        return true;
    }

    private static void startChanges() {
        final long requestGeneration = generation;
        changesCall = RebekkaServices.watchBadgeChanges(cursor, (result, error) -> {
            if (!acceptCallback(requestGeneration)) return;
            changesCall = null;
            long now = SystemClock.elapsedRealtime();
            if ("HTTP 404".equals(error) || "HTTP 405".equals(error)) {
                fallbackUntil = now + 60000;
                return;
            }
            String revision = result == null ? "" : result.optString("revision");
            if (error != null || !revision.matches("[A-Za-z0-9_-]{1,160}")) {
                nextChanges = now + ("HTTP 429".equals(error) ? retryAfter(result) : retryDelay);
                retryDelay = Math.min(30000, retryDelay * 2);
                if ("HTTP 401".equals(error) || "HTTP 403".equals(error)) {
                    rejectCredential();
                }
                return;
            }
            retryDelay = 1000;
            nextChanges = now + 1050; // <= 57 requests/min even when admin events are frequent.
            if (!revision.equals(cursor) || result.optBoolean("changed")) {
                RebekkaSharedProfiles.invalidate();
                wantRefresh = true;
                refreshSerial++;
                for (Entry entry : USERS.values()) entry.checked = 0;
                // Begin refresh immediately, not on the next scheduled one-second UI tick.
                if (foreground && !requestPending && now >= nextBatch) startBatch(visibleUsers(), now);
            }
            cursor = revision; // Never consume batch revision: its database snapshot may be older.
        });
    }

    private static void startBatch(ArrayList<Long> visible, long now) {
        if (visible.isEmpty() || ApplicationLoader.mainInterfacePaused || !RebekkaServices.isBadgeDisplayEnabled() || rejectedCredential) return;
        // Oldest entries first; multiple pages of a very large screen cannot starve later names.
        Collections.sort(visible, (a, b) -> {
            Entry left = USERS.get(a), right = USERS.get(b);
            return Long.compare(left == null ? 0 : left.checked, right == null ? 0 : right.checked);
        });
        final ArrayList<Long> ids = new ArrayList<>(visible.subList(0, Math.min(64, visible.size())));
        final long requestGeneration = generation;
        final long requestedRefresh = refreshSerial;
        requestPending = true;
        wantRefresh = visible.size() > 64;
        nextBatch = now + 2100; // <= 29/min, below server's 30/min cap.
        batchCall = RebekkaServices.requestBadgeBatch(ids, (result, error) -> {
            if (!acceptCallback(requestGeneration)) return;
            batchCall = null;
            requestPending = false;
            if (!RebekkaServices.isBadgeDisplayEnabled()) return;
            if ("HTTP 404".equals(error) || "HTTP 405".equals(error)) {
                fallbackUntil = SystemClock.elapsedRealtime() + 60000;
                if (changesCall != null) changesCall.cancel();
                changesCall = null;
                return;
            }
            JSONObject users = result == null ? null : result.optJSONObject("users");
            if (error != null || users == null) {
                if ("HTTP 401".equals(error) || "HTTP 403".equals(error)) { rejectCredential(); return; }
                wantRefresh = true;
                nextBatch = SystemClock.elapsedRealtime() + ("HTTP 429".equals(error) ? retryAfter(result) : 10000);
                return;
            }
            // A server change can race the database snapshot behind this response.
            // Never mark an older page fresh in a newer invalidation generation.
            if (requestedRefresh != refreshSerial) { wantRefresh = true; return; }
            for (long id : ids) {
                if (users.optJSONArray(Long.toString(id)) == null) {
                    wantRefresh = true;
                    nextBatch = SystemClock.elapsedRealtime() + 10000;
                    return; // Keep the complete previous cache on a malformed partial response.
                }
            }
            for (long id : ids) {
                JSONArray badges = users.optJSONArray(Long.toString(id));
                if (badges != null) apply(id, badges);
            }
            if (visible.size() > 64 && requestedRefresh == refreshSerial) {
                wantRefresh = false;
                for (long id : visible) {
                    Entry entry = USERS.get(id);
                    if (entry == null || entry.checked == 0) { wantRefresh = true; break; }
                }
            }
        });
    }

    private static void legacyTick(ArrayList<Long> visible, long now) {
        if (requestPending || now < nextBatch) return;
        long candidate = 0, oldest = Long.MAX_VALUE;
        for (long id : visible) {
            Entry entry = USERS.get(id);
            long checked = entry == null ? 0 : entry.checked;
            if ((checked == 0 || now - checked >= REFRESH_MS) && checked < oldest) { candidate = id; oldest = checked; }
        }
        if (candidate == 0) return;
        final long userId = candidate, requestGeneration = generation;
        requestPending = true;
        nextBatch = now + 1050;
        batchCall = RebekkaServices.requestBadgePeer(userId, (result, error) -> {
            if (!acceptCallback(requestGeneration)) return;
            batchCall = null;
            requestPending = false;
            if ("HTTP 401".equals(error) || "HTTP 403".equals(error)) { rejectCredential(); return; }
            if (RebekkaServices.isBadgeDisplayEnabled() && error == null && result != null
                    && Long.toString(userId).equals(result.optString("telegram_id"))) apply(userId, result.optJSONArray("badges"));
            else nextBatch = SystemClock.elapsedRealtime() + ("HTTP 429".equals(error) ? retryAfter(result) : 5000);
        });
    }

    private static long retryAfter(JSONObject result) {
        return Math.max(1, Math.min(3600, result == null ? 60 : result.optLong("retry_after", 60))) * 1000;
    }

    private static void rejectCredential() {
        RebekkaSharedProfiles.onReadAccessChanged();
        rejectedCredential = true;
        RebekkaServices.rejectBadgeAccess();
        stopRequests();
        USERS.clear();
        IMAGES.clear();
        notifyViews(0);
    }

    private static void apply(long userId, JSONArray badges) {
        Entry fresh = parse(badges);
        fresh.checked = SystemClock.elapsedRealtime();
        Entry previous = USERS.put(userId, fresh);
        while (USERS.size() > MAX_USERS) USERS.remove(USERS.keySet().iterator().next());
        if (previous == null || !previous.revision.equals(fresh.revision)) notifyViews(userId);
        for (Badge badge : fresh.badges) loadImage(badge.path);
    }

    private static Entry parse(JSONArray array) {
        Entry entry = new Entry();
        if (array == null) return entry;
        StringBuilder revision = new StringBuilder();
        for (int i = 0; i < Math.min(array.length(), 20) && entry.badges.size() < MAX_BADGES; i++) {
            JSONObject value = array.optJSONObject(i);
            if (value == null) continue;
            String path = value.optString("image_url");
            if (path.startsWith(RebekkaServices.ORIGIN + "/badges/")) path = path.substring(RebekkaServices.ORIGIN.length());
            if (!path.matches("/badges/[A-Za-z0-9_-]{1,100}\\.png")) continue;
            String label = value.optString("label");
            if (label.length() > 100) label = label.substring(0, 100);
            String description = value.optString("description");
            if (description.length() > 600) description = description.substring(0, 600);
            entry.badges.add(new Badge(path, label, description));
            revision.append(path).append('\n').append(label).append('\n').append(description).append('\n');
        }
        entry.revision = revision.toString();
        return entry;
    }

    /** Decorates display text only. Strip old local spans before reusing a copied title. */
    public static CharSequence decorate(long userId, CharSequence name) {
        CharSequence clean = strip(name);
        if (userId <= 0 || clean == null || clean.length() == 0 || !RebekkaServices.isBadgeDisplayEnabled()) return clean;
        Entry entry = USERS.get(userId);
        if (entry == null || entry.badges.isEmpty()) return clean;
        SpannableStringBuilder output = new SpannableStringBuilder(clean);
        for (Badge badge : entry.badges) {
            Bitmap bitmap = IMAGES.get(badge.path);
            if (bitmap == null || bitmap.isRecycled()) continue;
            int offset = output.length();
            output.append("\u00a0\ufffc");
            output.setSpan(new BadgeSpan(bitmap, badge.label, badge.description), offset, output.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return output;
    }

    public static CharSequence strip(CharSequence text) {
        if (!(text instanceof Spanned)) return text;
        BadgeSpan[] badges = ((Spanned) text).getSpans(0, text.length(), BadgeSpan.class);
        if (badges.length == 0) return text;
        SpannableStringBuilder clean = new SpannableStringBuilder(text);
        for (int i = badges.length - 1; i >= 0; i--) {
            int start = clean.getSpanStart(badges[i]), end = clean.getSpanEnd(badges[i]);
            clean.removeSpan(badges[i]);
            if (start >= 0 && end >= start) clean.delete(start, end);
        }
        return clean;
    }

    /** Preserve the local badge suffix when a long username is shortened. Other text is unchanged. */
    public static CharSequence ellipsize(CharSequence text, TextPaint paint, float width, TextUtils.TruncateAt where) {
        if (!(text instanceof Spanned) || where != TextUtils.TruncateAt.END) return TextUtils.ellipsize(text, paint, width, where);
        Spanned spanned = (Spanned) text;
        BadgeSpan[] spans = spanned.getSpans(0, text.length(), BadgeSpan.class);
        if (spans.length == 0) return TextUtils.ellipsize(text, paint, width, where);
        java.util.Arrays.sort(spans, (a, b) -> Integer.compare(spanned.getSpanStart(a), spanned.getSpanStart(b)));
        int suffixStart = spanned.getSpanStart(spans[0]);
        int suffixEnd = suffixStart;
        float suffixWidth = 0;
        int count = 0;
        for (BadgeSpan span : spans) {
            int start = spanned.getSpanStart(span), end = spanned.getSpanEnd(span);
            if (start != suffixEnd || end <= start) return TextUtils.ellipsize(text, paint, width, where);
            suffixEnd = end;
            int size = span.getSize(paint, text, start, end, null);
            if (suffixWidth + size <= Math.max(0, width)) { suffixWidth += size; count++; }
            else break;
        }
        if (spanned.getSpanEnd(spans[spans.length - 1]) != text.length()) return TextUtils.ellipsize(text, paint, width, where);
        CharSequence base = TextUtils.ellipsize(text.subSequence(0, suffixStart), paint, Math.max(0, width - suffixWidth), where);
        SpannableStringBuilder output = new SpannableStringBuilder(base);
        for (int i = 0; i < count; i++) {
            int offset = output.length();
            int start = spanned.getSpanStart(spans[i]), end = spanned.getSpanEnd(spans[i]);
            output.append(text.subSequence(start, end));
            output.setSpan(spans[i], offset, output.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return output;
    }

    public static boolean hasBadges(CharSequence text) {
        return text instanceof Spanned && ((Spanned) text).getSpans(0, text.length(), BadgeSpan.class).length > 0;
    }

    public static void bind(android.widget.TextView view, long userId, CharSequence text) {
        final CharSequence base = strip(text);
        watch(view, userId, label -> setBoundText((android.widget.TextView) label, userId, base));
        view.addOnLayoutChangeListener((label, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft) setBoundText((android.widget.TextView) label, userId, base);
        });
        setBoundText(view, userId, base);
    }

    private static void setBoundText(android.widget.TextView view, long userId, CharSequence base) {
        CharSequence decorated = decorate(userId, base);
        int width = view.getWidth() - view.getCompoundPaddingLeft() - view.getCompoundPaddingRight();
        if (width > 0 && hasBadges(decorated)) decorated = ellipsize(decorated, view.getPaint(), width, TextUtils.TruncateAt.END);
        view.setText(decorated);
    }

    private static void notifyViews(long userId) {
        // A callback may replace its binding; iterate a snapshot, never a live WeakHashMap iterator.
        ArrayList<View> targets = new ArrayList<>();
        for (Map.Entry<View, Binding> item : VIEWS.entrySet()) {
            if ((userId == 0 || item.getValue().userIds.contains(userId)) && item.getKey() != null) targets.add(item.getKey());
        }
        for (View view : targets) {
            Binding binding = VIEWS.get(view);
            if (binding != null && binding.refresh != null) binding.refresh.refresh(view);
        }
    }

    /** A shared appearance refresh reuses visible-cell bindings without changing Telegram names. */
    static void onSharedProfilesChanged(long userId) { notifyViews(userId); }

    private static void loadImage(String path) {
        if (IMAGES.containsKey(path) || IMAGE_PENDING.containsKey(path) || IMAGE_PENDING.size() >= MAX_IMAGES) return;
        IMAGE_PENDING.put(path, true);
        final long imageGeneration = generation;
        IMAGE_IO.execute(() -> {
            HttpURLConnection connection = null;
            Bitmap image = null;
            try {
                if (imageGeneration != generation || ApplicationLoader.mainInterfacePaused || !RebekkaServices.isBadgeDisplayEnabled()) return;
                connection = (HttpURLConnection) new URL(RebekkaServices.ORIGIN + path).openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);
                if (connection.getResponseCode() != 200) return;
                byte[] bytes;
                try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192]; int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (output.size() + count > 2097152) return;
                        output.write(buffer, 0, count);
                    }
                    bytes = output.toByteArray();
                }
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outWidth > 512 || bounds.outHeight > 512) return;
                image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            } catch (Exception ignored) { }
            finally {
                if (connection != null) connection.disconnect();
                final Bitmap bitmap = image;
                AndroidUtilities.runOnUIThread(() -> {
                    if (imageGeneration != generation) { if (bitmap != null) bitmap.recycle(); return; }
                    IMAGE_PENDING.remove(path);
                    if (bitmap == null || ApplicationLoader.mainInterfacePaused || !RebekkaServices.isBadgeDisplayEnabled()) { if (bitmap != null) bitmap.recycle(); return; }
                    IMAGES.put(path, bitmap);
                    // Do not recycle evicted bitmaps: a visible span can still reference one.
                    while (IMAGES.size() > MAX_IMAGES) IMAGES.remove(IMAGES.keySet().iterator().next());
                    ArrayList<Long> affected = new ArrayList<>();
                    for (Map.Entry<Long, Entry> entry : USERS.entrySet()) {
                        for (Badge badge : entry.getValue().badges) {
                            if (badge.path.equals(path)) { affected.add(entry.getKey()); break; }
                        }
                    }
                    for (long userId : affected) notifyViews(userId);
                });
            }
        });
    }

    public static final class BadgeSpan extends ReplacementSpan {
        private final Bitmap bitmap;
        public final String label, description;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        BadgeSpan(Bitmap bitmap) { this(bitmap, "", ""); }
        BadgeSpan(Bitmap bitmap, String label, String description) {
            this.bitmap = bitmap; this.label = label; this.description = description;
        }
        @Override public int getSize(Paint textPaint, CharSequence text, int start, int end, Paint.FontMetricsInt metrics) {
            return Math.round(textPaint.getTextSize() * 1.24f);
        }
        @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint textPaint) {
            float size = textPaint.getTextSize() * 1.12f;
            float center = y + (textPaint.ascent() + textPaint.descent()) * .5f;
            float height = size, width = size;
            if (bitmap.getWidth() > bitmap.getHeight()) height *= bitmap.getHeight() / (float) bitmap.getWidth();
            else width *= bitmap.getWidth() / (float) bitmap.getHeight();
            paint.setAlpha(textPaint.getAlpha());
            canvas.drawBitmap(bitmap, null, new RectF(x + textPaint.getTextSize() * .12f, center - height * .5f, x + textPaint.getTextSize() * .12f + width, center + height * .5f), paint);
        }
    }
}
