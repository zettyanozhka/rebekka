package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.rebekka.RebekkaPrivacyPolicy;

/** Device-local, opt-in RPC suppression. This is not a guarantee of anonymity. */
public final class RebekkaPrivacy {
    private static volatile boolean loaded;
    private static volatile boolean ghost;
    private static volatile boolean readMessages = true;
    private static volatile boolean readStories = true;
    private static volatile boolean online = true;
    private static volatile boolean typing = true;
    private static volatile boolean autoOffline;
    private static volatile boolean readOnOutgoing;
    private static volatile boolean silentSend;
    private static volatile boolean delayedSend;
    private static volatile boolean readOnReaction;
    private static volatile int lockedOptions;

    private RebekkaPrivacy() { }

    private static SharedPreferences preferences() {
        Context context = ApplicationLoader.applicationContext;
        return context == null ? null : context.getSharedPreferences("rebekka_privacy", Context.MODE_PRIVATE);
    }

    private static synchronized void load() {
        if (loaded) return;
        SharedPreferences prefs = preferences();
        if (prefs == null) return;
        ghost = prefs.getBoolean("ghost", false);
        readMessages = prefs.getBoolean("readMessages", true);
        readStories = prefs.getBoolean("readStories", true);
        online = prefs.getBoolean("online", true);
        typing = prefs.getBoolean("typing", true);
        autoOffline = prefs.getBoolean("autoOffline", false);
        readOnOutgoing = prefs.getBoolean("readOnOutgoing", false);
        silentSend = prefs.getBoolean("silentSend", false);
        delayedSend = prefs.getBoolean("delayedSend", false);
        readOnReaction = prefs.getBoolean("readOnReaction", false);
        lockedOptions = prefs.getInt("lockedOptions", 0) & 31;
        loaded = true;
    }

    private static void save() {
        SharedPreferences prefs = preferences();
        if (prefs != null) prefs.edit().putBoolean("ghost", ghost)
                .putBoolean("readMessages", readMessages).putBoolean("readStories", readStories)
                .putBoolean("online", online).putBoolean("typing", typing)
                .putBoolean("autoOffline", autoOffline).putBoolean("readOnOutgoing", readOnOutgoing)
                .putBoolean("silentSend", silentSend).putBoolean("delayedSend", delayedSend)
                .putBoolean("readOnReaction", readOnReaction).putInt("lockedOptions", lockedOptions).apply();
    }

    public static boolean isGhostEnabled() { load(); return ghost; }
    public static void setGhostEnabled(boolean value) { load(); ghost = value; save(); }
    public static boolean isReadMessagesHidden() { load(); return RebekkaPrivacyPolicy.suppress(ghost, readMessages); }
    public static boolean isReadStoriesHidden() { load(); return RebekkaPrivacyPolicy.suppress(ghost, readStories); }
    public static boolean isOnlineHidden() { load(); return RebekkaPrivacyPolicy.suppress(ghost, online); }
    public static boolean isTypingHidden() { load(); return RebekkaPrivacyPolicy.suppress(ghost, typing); }
    public static boolean isReadMessagesOptionEnabled() { load(); return readMessages; }
    public static boolean isReadStoriesOptionEnabled() { load(); return readStories; }
    public static boolean isOnlineOptionEnabled() { load(); return online; }
    public static boolean isTypingOptionEnabled() { load(); return typing; }
    public static void setReadMessagesHidden(boolean value) { load(); if (!isOptionLocked("readMessages")) { readMessages = value; save(); } }
    public static void setReadStoriesHidden(boolean value) { load(); if (!isOptionLocked("readStories")) { readStories = value; save(); } }
    public static void setOnlineHidden(boolean value) { load(); if (!isOptionLocked("online")) { online = value; save(); } }
    public static void setTypingHidden(boolean value) { load(); if (!isOptionLocked("typing")) { typing = value; save(); } }
    public static boolean isAutoOfflineEnabled() { load(); return autoOffline; }
    public static void setAutoOfflineEnabled(boolean value) { load(); if (!isOptionLocked("autoOffline")) { autoOffline = value; save(); } }
    public static boolean isAutoOfflineActive() { load(); return ghost && autoOffline; }
    public static boolean isReadOnOutgoingEnabled() { load(); return readOnOutgoing; }
    public static void setReadOnOutgoingEnabled(boolean value) { load(); readOnOutgoing = value; save(); }
    public static boolean isSilentSendEnabled() { load(); return silentSend; }
    public static void setSilentSendEnabled(boolean value) { load(); silentSend = value; save(); }
    public static boolean isDelayedSendEnabled() { load(); return delayedSend; }
    public static void setDelayedSendEnabled(boolean value) { load(); delayedSend = value; save(); }
    public static boolean isReadOnReactionEnabled() { load(); return readOnReaction; }
    public static void setReadOnReactionEnabled(boolean value) { load(); readOnReaction = value; save(); }

    /** UI-value protection only, not a PIN/security boundary. Master OFF still disables all Ghost guards. */
    public static boolean isOptionLocked(String key) { load(); return (lockedOptions & optionBit(key)) != 0; }
    public static synchronized void setOptionLocked(String key, boolean value) {
        load();
        int bit = optionBit(key);
        if (bit == 0) throw new IllegalArgumentException("Unknown Ghost option");
        lockedOptions = value ? lockedOptions | bit : lockedOptions & ~bit;
        save();
    }
    private static int optionBit(String key) {
        if ("readMessages".equals(key)) return 1;
        if ("readStories".equals(key)) return 2;
        if ("online".equals(key)) return 4;
        if ("typing".equals(key)) return 8;
        if ("autoOffline".equals(key)) return 16;
        return 0;
    }

    public static boolean shouldReadOnReaction(boolean privateChat, boolean expiring) {
        load();
        return RebekkaPrivacyPolicy.readOnOutgoing(ghost, readMessages, readOnReaction, privateChat, expiring, false);
    }

    public static boolean shouldKeepOffline() { return isOnlineHidden() || isAutoOfflineActive(); }

    public static boolean shouldReadOnOutgoing(boolean privateChat, boolean expiring, boolean scheduled) {
        load();
        return RebekkaPrivacyPolicy.readOnOutgoing(ghost, readMessages, readOnOutgoing, privateChat, expiring, scheduled);
    }

    public static boolean shouldHideRead(long dialogId, boolean expiring) {
        load();
        return RebekkaPrivacyPolicy.suppressRead(ghost, readMessages,
                DialogObject.isEncryptedDialog(dialogId), expiring);
    }
}
