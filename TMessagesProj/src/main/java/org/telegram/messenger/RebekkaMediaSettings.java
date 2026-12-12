package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

/** Local media preferences. Does not grant Premium, change RPC limits or alter part sizes. */
public final class RebekkaMediaSettings {
    public static final int DOWNLOAD_OFF = 0, DOWNLOAD_FAST = 1, DOWNLOAD_ULTRA = 2;
    public static final int EXTENDED_RECENT_LIMIT = 1000;

    private RebekkaMediaSettings() { }

    private static SharedPreferences prefs() {
        Context context = ApplicationLoader.applicationContext;
        return context == null ? null : context.getSharedPreferences("rebekka_media", Context.MODE_PRIVATE);
    }

    private static boolean get(String key, boolean fallback) {
        SharedPreferences p = prefs();
        return p == null ? fallback : p.getBoolean(key, fallback);
    }

    private static void set(String key, boolean value) {
        SharedPreferences p = prefs();
        if (p != null) p.edit().putBoolean(key, value).apply();
    }

    public static boolean defaultFrontCamera() { return get("frontCamera", true); }
    public static void setDefaultFrontCamera(boolean value) { set("frontCamera", value); }
    public static boolean rememberLastCamera() { return get("rememberCamera", false); }
    public static void setRememberLastCamera(boolean value) { set("rememberCamera", value); }
    public static boolean initialFrontCamera() { return rememberLastCamera() ? get("lastFrontCamera", defaultFrontCamera()) : defaultFrontCamera(); }
    public static void recordLastCamera(boolean front) {
        if (rememberLastCamera()) set("lastFrontCamera", front);
    }
    public static boolean staticZoom() { return get("staticZoom", false); }
    public static void setStaticZoom(boolean value) { set("staticZoom", value); }
    public static boolean extendedRecentStickers() { return get("extendedRecentStickers", false); }
    public static void setExtendedRecentStickers(boolean value) { set("extendedRecentStickers", value); }
    public static boolean uploadAcceleration() { return get("uploadAcceleration", false); }
    public static void setUploadAcceleration(boolean value) { set("uploadAcceleration", value); }

    public static int downloadMode() {
        SharedPreferences p = prefs();
        return normalizeDownloadMode(p == null ? DOWNLOAD_OFF : p.getInt("downloadMode", DOWNLOAD_OFF));
    }

    public static void setDownloadMode(int mode) {
        SharedPreferences p = prefs();
        if (p != null) p.edit().putInt("downloadMode", normalizeDownloadMode(mode)).apply();
    }

    public static int normalizeDownloadMode(int mode) { return Math.max(DOWNLOAD_OFF, Math.min(DOWNLOAD_ULTRA, mode)); }

    /** Preserve Telegram's safe fallback (LIMIT_INVALID) and its slow-network policy. */
    public static int downloadRequests(int original, int mode, boolean slowOrFallback) {
        if (slowOrFallback || normalizeDownloadMode(mode) == DOWNLOAD_OFF) return original;
        return Math.max(original, normalizeDownloadMode(mode) == DOWNLOAD_FAST ? 8 : 16);
    }

    public static int uploadRequests(int original, boolean enabled, boolean slowNetwork) {
        if (!enabled || slowNetwork) return original;
        return Math.min(32, Math.max(original, original * 2));
    }

    /** Server refreshes may update file references, but cannot erase the local-only tail. */
    public static <T> java.util.ArrayList<T> mergeRecentHistory(java.util.List<T> local, java.util.List<T> remote,
                                                              java.util.function.ToLongFunction<T> identity) {
        java.util.ArrayList<T> merged = new java.util.ArrayList<>();
        java.util.HashMap<Long, T> fresh = new java.util.HashMap<>();
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        for (T item : remote) fresh.put(identity.applyAsLong(item), item);
        for (T item : local) {
            if (merged.size() >= EXTENDED_RECENT_LIMIT) break;
            long id = identity.applyAsLong(item);
            if (seen.add(id)) merged.add(fresh.containsKey(id) ? fresh.get(id) : item);
        }
        for (T item : remote) {
            if (merged.size() >= EXTENDED_RECENT_LIMIT) break;
            if (seen.add(identity.applyAsLong(item))) merged.add(item);
        }
        return merged;
    }

    /** CameraX and offline Vosk are not bundled; these are capabilities, not saved dummy toggles. */
    public static boolean supportsCameraX() { return false; }
    public static boolean supportsOfflineVosk() { return false; }
}
