package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.tgnet.TLRPC;

/** Local channel-opening warnings only; Telegram still decides whether history is accessible. */
public final class RebekkaChannelRestrictions {
    private static final String PREFERENCES = "rebekka_channel_restrictions";
    private static final String IGNORE_WARNINGS = "ignore_client_warnings";

    private RebekkaChannelRestrictions() { }

    private static SharedPreferences preferences() {
        Context context = ApplicationLoader.applicationContext;
        return context == null ? null : context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled() {
        SharedPreferences preferences = preferences();
        if (preferences == null) return true;
        try {
            return preferences.getBoolean(IGNORE_WARNINGS, true);
        } catch (ClassCastException ignored) {
            return true;
        }
    }

    public static void setEnabled(boolean enabled) {
        SharedPreferences preferences = preferences();
        if (preferences != null) preferences.edit().putBoolean(IGNORE_WARNINGS, enabled).apply();
    }

    public static boolean shouldIgnore(TLRPC.Chat chat) {
        return chat != null && ChatObject.isChannel(chat)
                && !(chat instanceof TLRPC.TL_channelForbidden) && isEnabled();
    }
}
