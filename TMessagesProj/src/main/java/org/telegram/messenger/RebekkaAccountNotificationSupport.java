package org.telegram.messenger;

import android.content.Intent;
import android.net.Uri;

import org.telegram.messenger.rebekka.AccountNotificationKey;

/** PendingIntent extras are not identity; capture slot and owner in data as well. */
public final class RebekkaAccountNotificationSupport {
    private static final String OWNER = "rebekka_notification_owner";

    private RebekkaAccountNotificationSupport() {}

    public static void scope(Intent intent, int account, String purpose, long dialog,
                             long topic, int message, int action) {
        if (!RebekkaAccountRegistry.isDynamicEnabled()) return;
        long owner = UserConfig.getInstance(account).getClientUserId();
        intent.setData(Uri.parse(AccountNotificationKey.intentData(account, owner, purpose,
                dialog, topic, message, action)));
        intent.putExtra("currentAccount", account);
        intent.putExtra(OWNER, owner);
    }

    /** Old unscoped notifications remain valid; new actions cannot cross logout/relogin. */
    public static boolean isValidAccount(Intent intent, int account) {
        return intent != null && UserConfig.isValidAccount(account)
                && (!intent.hasExtra(OWNER) || intent.getLongExtra(OWNER, 0)
                == UserConfig.getInstance(account).getClientUserId());
    }

    public static boolean hasCapturedOwner(Intent intent) {
        return intent != null && intent.hasExtra(OWNER);
    }
}
