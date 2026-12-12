package org.telegram.messenger.rebekka;

import java.util.Calendar;
import java.util.TimeZone;
import java.util.List;
import java.util.HashSet;

/** Pure policy shared by the retained-message store and host tests. */
public final class RebekkaDeletedPolicy {
    public static final int NEVER = 0, MONTHS_12 = 1, MONTHS_6 = 2, MONTHS_3 = 3, MONTH_1 = 4, WEEK = 5;
    private RebekkaDeletedPolicy() { }
    public static int normalizeRetention(int value) { return value >= 0 && value <= WEEK ? value : NEVER; }
    public static long expiresAt(long deletedAt, int retention, TimeZone zone) {
        if (deletedAt <= 0 || normalizeRetention(retention) == NEVER) return 0;
        Calendar calendar = Calendar.getInstance(zone);
        calendar.setTimeInMillis(deletedAt);
        if (retention == WEEK) calendar.add(Calendar.DAY_OF_MONTH, 7);
        else calendar.add(Calendar.MONTH, retention == MONTHS_12 ? 12 : retention == MONTHS_6 ? 6 : retention == MONTHS_3 ? 3 : 1);
        return calendar.getTimeInMillis();
    }
    public static boolean expired(long expiration, long now) { return expiration > 0 && expiration <= now; }
    public static boolean mayKeep(boolean ordinary, boolean cloud, boolean protectedContent, boolean expiring,
                                  boolean ephemeral, boolean allowedMedia, int id, int serializedSize) {
        return ordinary && cloud && !protectedContent && !expiring && !ephemeral && allowedMedia
                && id > 0 && serializedSize > 0 && serializedSize <= 1024 * 1024;
    }
    public static boolean matchesDelete(long dialogId, boolean channel, long updateDialogId) {
        return updateDialogId == 0 ? !channel : dialogId == updateDialogId;
    }
    /** Positive ids in descending order. direction: -1 older, +1 newer, 0 around anchor. */
    public static HashSet<Integer> pageWindow(List<Integer> ids, int count, int anchor, int direction) {
        HashSet<Integer> kept = new HashSet<>();
        if (count <= 0) { kept.addAll(ids); return kept; }
        int start = 0;
        if (direction > 0) start = Math.max(0, ids.size() - count);
        else if (direction == 0) {
            int center = 0;
            while (center < ids.size() && ids.get(center) > anchor) center++;
            start = Math.max(0, Math.min(ids.size() - count, center - count / 2));
        }
        for (int i = start; i < Math.min(ids.size(), start + count); i++) kept.add(ids.get(i));
        return kept;
    }
}
