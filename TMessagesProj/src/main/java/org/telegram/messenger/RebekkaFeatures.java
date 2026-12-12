package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

/** Device-local options. Never changes the server premium flag, limits or account credentials. */
public final class RebekkaFeatures {
    private RebekkaFeatures() { }

    private static SharedPreferences prefs() {
        Context context = ApplicationLoader.applicationContext;
        return context == null ? null : context.getSharedPreferences("rebekka_features", Context.MODE_PRIVATE);
    }

    public static boolean get(String key) {
        // Rebekka never opts into Telegram's sponsored inventory, including
        // installations which saved the former default-off switch as false.
        if ("hideAds".equals(key)) return true;
        SharedPreferences prefs = prefs();
        // Appearance is available immediately. Keep an explicit user opt-out;
        // all unrelated features retain their existing default-off policy.
        return prefs != null && prefs.getBoolean(key, "localPremium".equals(key));
    }

    public static void set(String key, boolean value) {
        SharedPreferences prefs = prefs();
        if (prefs != null) prefs.edit().putBoolean(key, value).apply();
        if ("localPremium".equals(key)) RebekkaLocalPremium.refreshAll();
    }

    public static int getStickerScalePercent() {
        SharedPreferences prefs = prefs();
        return prefs == null ? 100 : Math.max(60, Math.min(120, prefs.getInt("stickerScale", 100)));
    }

    public static void setStickerScalePercent(int value) {
        SharedPreferences prefs = prefs();
        if (prefs != null) prefs.edit().putInt("stickerScale", Math.max(60, Math.min(120, value))).apply();
    }

    public static boolean exactNumbers() { return get("exactNumbers"); }
    public static boolean showSeconds() { return get("showSeconds"); }
    public static boolean hideReactions() { return get("hideReactions"); }
    public static boolean hideStickerTime() { return get("hideStickerTime"); }
    public static boolean hideAds() { return get("hideAds"); }

    /** Drop only protocol-marked ads, preserving ordinary posts and caller lists. */
    public static java.util.ArrayList<MessageObject> withoutSponsoredMessages(java.util.ArrayList<MessageObject> messages) {
        if (!hideAds() || messages == null) return messages;
        java.util.ArrayList<MessageObject> filtered = null;
        for (int i = 0; i < messages.size(); i++) {
            MessageObject message = messages.get(i);
            if (message != null && message.isSponsored()) {
                if (filtered == null) filtered = new java.util.ArrayList<>(messages.subList(0, i));
            } else if (filtered != null) {
                filtered.add(message);
            }
        }
        return filtered == null ? messages : filtered;
    }
    public static boolean localPremium() { return get("localPremium"); }
    public static boolean yandexMaps() { return get("yandexMaps"); }
    public static boolean haptics() { return !get("disableHaptics"); }
    public static boolean filterZalgo() { return get("filterZalgo"); }
    public static boolean hidePhone() { return get("hidePhone"); }
    public static boolean hideForwardButton() { return get("hideForwardButton"); }
    public static boolean editedIcon() { return get("editedIcon"); }

    /** 0=off, 1=Telegram API, 2=Bot API. This is display only. */
    public static int profileIds() { return integer("profileIds", 0, 2); }
    public static void setProfileIds(int value) { putInteger("profileIds", value, 2); }
    /** 0=reaction, 1=reply, 2=copy ordinary text, 3=disabled. */
    public static int doubleTapAction(boolean outgoing) { return integer(outgoing ? "doubleTapOut" : "doubleTapIn", 0, 3); }
    public static void setDoubleTapAction(boolean outgoing, int value) { putInteger(outgoing ? "doubleTapOut" : "doubleTapIn", value, 3); }

    private static int integer(String key, int fallback, int max) {
        SharedPreferences preferences = prefs();
        if (preferences == null) return fallback;
        try { return Math.max(0, Math.min(max, preferences.getInt(key, fallback))); }
        catch (ClassCastException ignored) { return fallback; }
    }
    private static void putInteger(String key, int value, int max) {
        SharedPreferences preferences = prefs();
        if (preferences != null) preferences.edit().putInt(key, Math.max(0, Math.min(max, value))).apply();
    }

    public static android.net.Uri locationUri(double lat, double lon) {
        if (!yandexMaps()) return android.net.Uri.parse("geo:" + lat + "," + lon + "?q=" + lat + "," + lon);
        return android.net.Uri.parse("https://yandex.ru/maps/").buildUpon()
                .appendQueryParameter("ll", String.format(java.util.Locale.US, "%.6f,%.6f", lon, lat))
                .appendQueryParameter("pt", String.format(java.util.Locale.US, "%.6f,%.6f", lon, lat))
                .appendQueryParameter("z", "16").build();
    }

    public static android.net.Uri directionsUri(double lat, double lon, android.location.Location origin) {
        String to = String.format(java.util.Locale.US, "%.6f,%.6f", lat, lon);
        String from = origin == null ? "" : String.format(java.util.Locale.US, "%.6f,%.6f", origin.getLatitude(), origin.getLongitude());
        return android.net.Uri.parse("https://yandex.ru/maps/").buildUpon()
                .appendQueryParameter("rtext", from + "~" + to).appendQueryParameter("rtt", "auto").build();
    }
}
