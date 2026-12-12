package org.telegram.messenger.rebekka;

/** Full identities, never account-number arithmetic or lossy dialog hashes. */
public final class AccountNotificationKey {
    private AccountNotificationKey() {}

    private static void requireSlot(int account) {
        if (account < 0 || account == Integer.MAX_VALUE) throw new IllegalArgumentException("account slot");
    }

    public static String tag(int account, boolean summary, long dialog) {
        requireSlot(account);
        return "rebekka.messages/" + account + (summary ? "/summary" : "/dialog/" + dialog);
    }

    public static String intentData(int account, long owner, String purpose, long dialog,
                                    long topic, int message, int action) {
        requireSlot(account);
        if (owner <= 0 || purpose == null || !purpose.matches("[a-z][a-z_]{0,31}"))
            throw new IllegalArgumentException("notification identity");
        return "rebekka-notification://account/" + account + "/" + owner + "/" + purpose
                + "/" + dialog + "/" + topic + "/" + message + "/" + action;
    }
}
