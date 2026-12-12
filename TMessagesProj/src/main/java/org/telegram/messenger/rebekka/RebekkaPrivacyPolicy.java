package org.telegram.messenger.rebekka;

/** Pure decisions shared by production code and host-side tests. */
public final class RebekkaPrivacyPolicy {
    private RebekkaPrivacyPolicy() { }

    public static boolean suppress(boolean master, boolean option) {
        return master && option;
    }

    public static boolean suppressRead(boolean master, boolean option, boolean secret, boolean expiring) {
        // Never interfere with secret-chat or self-destruct/view-once protocols.
        return suppress(master, option) && !secret && !expiring;
    }

    public static boolean mayKeepText(boolean incoming, boolean secret, boolean expiring,
                                      boolean plainText, boolean protectedContent, boolean ephemeral,
                                      int messageId, int textLength) {
        return incoming && !secret && !expiring && plainText && !protectedContent && !ephemeral
                && messageId > 0 && textLength > 0;
    }

    public static boolean normalizeNotify(boolean requestedNotify, boolean defaultSilent, boolean retry) {
        return requestedNotify && (!defaultSilent || retry);
    }

    public static boolean mayRecordPerson(boolean known, boolean bot, boolean includeBots) {
        return known && (!bot || includeBots);
    }

    public static boolean readOnOutgoing(boolean master, boolean hideReads, boolean option,
                                          boolean privateChat, boolean expiring, boolean scheduled) {
        return master && hideReads && option && privateChat && !expiring && !scheduled;
    }

    public static boolean repeatOffline(boolean enabled, boolean observedOnline, int expires, int serverNow,
                                         long elapsedNow, long lastAttempt) {
        return enabled && observedOnline && expires > serverNow
                && (lastAttempt < 0 || elapsedNow - lastAttempt >= 15000L);
    }

    /** An explicit existing schedule always wins. Unsupported paths must pass ordinary=false. */
    public static int delayedSchedule(int existing, int serverNow, boolean enabled,
                                       boolean ordinary, boolean secret, boolean expiring, boolean retry) {
        if (existing != 0 || !enabled || !ordinary || secret || expiring || retry) return existing;
        if (serverNow <= 0 || serverNow > Integer.MAX_VALUE - 12) return existing;
        return serverNow + 12;
    }
}
