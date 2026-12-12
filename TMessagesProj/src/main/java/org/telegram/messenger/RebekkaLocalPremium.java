package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.rebekka.RebekkaLocalPremiumPolicy;
import org.telegram.tgnet.TLRPC;

/**
 * Per-owner visual overrides and shared Rebekka presentation. Never mutates a TL user, a premium
 * flag, Telegram storage or an outgoing request. Disabling the feature reveals
 * the untouched current server values again.
 */
public final class RebekkaLocalPremium {
    private RebekkaLocalPremium() { }
    private static final String PREFS = "rebekka_local_premium_v1";

    public static void showSettings(org.telegram.ui.ActionBar.BaseFragment fragment) {
        if (fragment != null) fragment.presentFragment(new org.telegram.ui.RebekkaLocalPremiumActivity());
    }

    private static SharedPreferences prefs() {
        Context context = ApplicationLoader.applicationContext;
        return context == null ? null : context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static long owner(int account) {
        if (!org.telegram.messenger.RebekkaAccountRegistry.contains(account)) return 0;
        UserConfig config = UserConfig.getInstance(account);
        return config.isClientActivated() ? config.getClientUserId() : 0;
    }

    private static String prefix(long owner) { return "u" + owner + "_"; }

    private static long renderOwner(TLRPC.User user) {
        if (user == null || user.id <= 0 || !RebekkaFeatures.localPremium()) return 0;
        for (int account : org.telegram.messenger.RebekkaAccountRegistry.iterationSlots()) {
            if (RebekkaLocalPremiumPolicy.isOwner(true, owner(account), user.id)) return user.id;
        }
        return 0;
    }

    public static boolean isLocalUser(TLRPC.User user) {
        if (renderOwner(user) > 0) return true;
        RebekkaSharedProfiles.Settings shared = remote(user);
        return shared != null && shared.premium;
    }

    private static RebekkaSharedProfiles.Settings remote(TLRPC.User user) {
        // Own-account preferences win; another device's published values cannot overwrite local choices.
        if (user == null || user.id <= 0 || RebekkaSharedProfiles.own(user.id)) return null;
        return RebekkaSharedProfiles.settings(user.id);
    }

    /** Presentation only; never use this to authorize a Telegram feature or RPC. */
    public static boolean premiumAppearance(TLRPC.User user) {
        return user != null && (user.premium || isLocalUser(user));
    }

    /** A genuine server status remains genuine when local mode only changes a color. */
    public static boolean explainsLocalAppearance(TLRPC.User user) {
        if (user == null || !isLocalUser(user)) return false;
        if (!user.premium) return true;
        RebekkaSharedProfiles.Settings shared = remote(user);
        if (shared == null) return hasStatusOverride(user);
        // A real subscriber's inherited Telegram status is not a fake/local subscription.
        TLRPC.EmojiStatus presented = emojiStatus(user);
        return DialogObject.getEmojiStatusDocumentId(presented) != DialogObject.getEmojiStatusDocumentId(user.emoji_status)
                || DialogObject.getEmojiStatusUntil(presented) != DialogObject.getEmojiStatusUntil(user.emoji_status);
    }

    public static void showInfo(Context context) {
        showInfo(context, null);
    }

    public static void showInfo(Context context, TLRPC.User user) {
        if (context == null) return;
        boolean ru = isRussian();
        String message = user != null && !user.premium
                ? (ru ? "Это статус локального Premium Rebekka. У этого аккаунта нет подписки Telegram Premium. Статус виден пользователям Rebekka."
                      : "This is a Rebekka local Premium status. This account does not have a Telegram Premium subscription. The status is visible to Rebekka users.")
                : (ru ? "Этот статус задан в Rebekka. Локальный Premium меняет только оформление и не открывает платные возможности Telegram."
                      : "This status is set in Rebekka. Local Premium changes appearance only and does not unlock paid Telegram features.");
        new org.telegram.ui.ActionBar.AlertDialog.Builder(context)
                .setTitle(ru ? "Локальный Premium" : "Local Premium")
                .setMessage(message)
                .setPositiveButton(ru ? "Понятно" : "OK", null).show();
    }

    private static boolean isRussian() {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language);
    }

    /** An explicit appearance-only alternative; never replaces the genuine purchase action. */
    public static android.widget.TextView createEnableAction(Context context,
            org.telegram.ui.ActionBar.BaseFragment fragment, Runnable dismiss) {
        if (context == null || fragment == null) return null;
        final int account = fragment.getCurrentAccount();
        final long expectedOwner = owner(account);
        if (expectedOwner <= 0 || UserConfig.getInstance(account).isPremium()) return null;
        android.widget.TextView button = new android.widget.TextView(context);
        button.setTag("rebekka_local_premium_action");
        button.setText(isRussian()
                ? (RebekkaFeatures.localPremium() ? "Настройки локального Premium\nТолько оформление Rebekka" : "Включить локальный Premium\nТолько оформление Rebekka")
                : (RebekkaFeatures.localPremium() ? "Local Premium settings\nRebekka appearance only" : "Enable local Premium\nRebekka appearance only"));
        button.setTextSize(14);
        button.setGravity(android.view.Gravity.CENTER);
        button.setMinHeight(AndroidUtilities.dp(56));
        button.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(8), AndroidUtilities.dp(12), AndroidUtilities.dp(8));
        button.setTextColor(org.telegram.ui.ActionBar.Theme.getColor(org.telegram.ui.ActionBar.Theme.key_dialogTextBlue, fragment.getResourceProvider()));
        button.setBackground(org.telegram.ui.ActionBar.Theme.getSelectorDrawable(false));
        button.setOnClickListener(view -> {
            if (UserConfig.selectedAccount != account || owner(account) != expectedOwner || fragment.getParentActivity() == null) return;
            RebekkaFeatures.set("localPremium", true);
            if (dismiss != null) dismiss.run();
            showSettings(fragment);
        });
        return button;
    }

    public static boolean hasStatusOverride(TLRPC.User user) {
        RebekkaSharedProfiles.Settings shared = remote(user);
        if (shared != null && shared.premium) return true;
        long owner = renderOwner(user);
        SharedPreferences p = prefs();
        return owner > 0 && p != null && p.contains(prefix(owner) + "status");
    }

    /** Effective presentation only; callers must never serialize this as a user update. */
    public static TLRPC.EmojiStatus emojiStatus(TLRPC.User user) {
        if (user == null) return null;
        RebekkaSharedProfiles.Settings shared = remote(user);
        if (shared != null && shared.premium) {
            if (shared.statusDocumentId <= 0 || RebekkaLocalPremiumPolicy.statusExpired(shared.statusUntil, System.currentTimeMillis() / 1000L))
                return new TLRPC.TL_emojiStatusEmpty();
            TLRPC.TL_emojiStatus result = new TLRPC.TL_emojiStatus();
            result.document_id = shared.statusDocumentId;
            if (shared.statusUntil > 0) { result.flags |= 1; result.until = shared.statusUntil; }
            return result;
        }
        long owner = renderOwner(user);
        SharedPreferences p = prefs();
        if (owner == 0 || p == null || !p.contains(prefix(owner) + "status")) return user.emoji_status;
        try {
            long documentId = p.getLong(prefix(owner) + "status", 0);
            int until = p.getInt(prefix(owner) + "until", 0);
            if (documentId <= 0 || RebekkaLocalPremiumPolicy.statusExpired(until, System.currentTimeMillis() / 1000L)) {
                return new TLRPC.TL_emojiStatusEmpty();
            }
            TLRPC.TL_emojiStatus result = new TLRPC.TL_emojiStatus();
            result.document_id = documentId;
            if (until > 0) { result.flags |= 1; result.until = until; }
            return result;
        } catch (ClassCastException ignored) {
            return user.emoji_status;
        }
    }

    /** null means use the unmodified Telegram value. */
    public static Integer color(TLRPC.User user, boolean profile) {
        RebekkaSharedProfiles.Settings shared = remote(user);
        if (shared != null && shared.premium) {
            int color = profile ? shared.profileColor : shared.nameColor;
            return color >= 0 || profile ? color : null;
        }
        long owner = renderOwner(user);
        SharedPreferences p = prefs();
        String key = prefix(owner) + (profile ? "profileColor" : "nameColor");
        if (owner == 0 || p == null || !p.contains(key)) return null;
        try {
            int value = p.getInt(key, profile ? -1 : 0);
            return RebekkaLocalPremiumPolicy.validColor(value, profile) ? value : null;
        } catch (ClassCastException ignored) { return null; }
    }

    /** null means use Telegram; zero explicitly clears the local reply/profile pattern. */
    public static Long pattern(TLRPC.User user, boolean profile) {
        RebekkaSharedProfiles.Settings shared = remote(user);
        if (shared != null && shared.premium) return profile ? shared.profilePattern : shared.namePattern;
        long owner = renderOwner(user);
        SharedPreferences p = prefs();
        String key = prefix(owner) + (profile ? "profilePattern" : "namePattern");
        if (owner == 0 || p == null || !p.contains(key)) return null;
        try { return Math.max(0, p.getLong(key, 0)); }
        catch (ClassCastException ignored) { return null; }
    }

    public static boolean setStatus(int account, long expectedOwner, long documentId, int until) {
        long owner = owner(account);
        SharedPreferences p = prefs();
        if (!RebekkaFeatures.localPremium() || owner <= 0 || owner != expectedOwner || p == null
                || !RebekkaLocalPremiumPolicy.validEmoji(documentId) || until < 0) return false;
        p.edit().putLong(prefix(owner) + "status", documentId)
                .putInt(prefix(owner) + "until", until).apply();
        refresh(account);
        return true;
    }

    /** Consumes only a self-status action while local mode is ON; no server RPC is sent. */
    public static boolean consumeStatus(int account, TLRPC.EmojiStatus status) {
        if (!RebekkaFeatures.localPremium() || owner(account) <= 0) return false;
        long documentId;
        int until = 0;
        if (status == null || status instanceof TLRPC.TL_emojiStatusEmpty) documentId = 0;
        else if (status instanceof TLRPC.TL_emojiStatus) {
            documentId = ((TLRPC.TL_emojiStatus) status).document_id;
            if ((((TLRPC.TL_emojiStatus) status).flags & 1) != 0) until = status.until;
        } else if (status instanceof TLRPC.TL_emojiStatusCollectible) {
            // Only the emoji artwork, never collectible ownership or its premium appearance.
            documentId = ((TLRPC.TL_emojiStatusCollectible) status).document_id;
            if ((((TLRPC.TL_emojiStatusCollectible) status).flags & 1) != 0) until = status.until;
        } else return true; // Unsupported local input must not escape as a paid server action.
        setStatus(account, owner(account), documentId, until);
        return true;
    }

    public static boolean setColors(int account, long expectedOwner, int nameColor, long namePattern,
                                    int profileColor, long profilePattern) {
        long owner = owner(account);
        SharedPreferences p = prefs();
        if (!RebekkaFeatures.localPremium() || owner <= 0 || owner != expectedOwner || p == null
                || !RebekkaLocalPremiumPolicy.validColor(nameColor, false)
                || !RebekkaLocalPremiumPolicy.validColor(profileColor, true)
                || namePattern < 0 || profilePattern < 0) return false;
        p.edit().putInt(prefix(owner) + "nameColor", nameColor)
                .putLong(prefix(owner) + "namePattern", namePattern)
                .putInt(prefix(owner) + "profileColor", profileColor)
                .putLong(prefix(owner) + "profilePattern", profilePattern).apply();
        refresh(account);
        return true;
    }

    public static void clear(int account, boolean statusOnly) {
        long owner = owner(account);
        SharedPreferences p = prefs();
        if (owner <= 0 || p == null) return;
        SharedPreferences.Editor e = p.edit().remove(prefix(owner) + "status").remove(prefix(owner) + "until");
        if (!statusOnly) e.remove(prefix(owner) + "nameColor").remove(prefix(owner) + "namePattern")
                .remove(prefix(owner) + "profileColor").remove(prefix(owner) + "profilePattern");
        e.apply();
        refresh(account);
    }

    public static void refreshAll() {
        for (int account : org.telegram.messenger.RebekkaAccountRegistry.iterationSlots()) {
            if (owner(account) > 0) refresh(account);
        }
    }

    private static void refresh(int account) {
        RebekkaSharedProfiles.schedulePublish(account);
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter nc = NotificationCenter.getInstance(account);
            TLRPC.User user = UserConfig.getInstance(account).getCurrentUser();
            nc.postNotificationName(NotificationCenter.userEmojiStatusUpdated, user);
            nc.postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_NAME
                    | MessagesController.UPDATE_MASK_AVATAR | MessagesController.UPDATE_MASK_EMOJI_STATUS);
            nc.postNotificationName(NotificationCenter.dialogsNeedReload);
        });
    }

    /** Snapshot this owner's effective presentation; never another user's cache or an outgoing TL object. */
    public static org.json.JSONObject sharedSettings(int account) throws Exception {
        long ownId = owner(account);
        SharedPreferences p = prefs();
        if (ownId <= 0 || p == null) throw new IllegalStateException("Account unavailable");
        boolean enabled = RebekkaFeatures.localPremium();
        TLRPC.User self = UserConfig.getInstance(account).getCurrentUser();
        TLRPC.EmojiStatus effectiveStatus = enabled ? emojiStatus(self) : null;
        Long effectiveDocument = enabled ? UserObject.getEmojiStatusDocumentId(effectiveStatus) : null;
        long status = effectiveDocument == null ? 0 : Math.max(0, effectiveDocument);
        int until = effectiveStatus == null ? 0 : Math.max(0, effectiveStatus.until);
        int nameColor = enabled ? UserObject.getColorId(self) : -1;
        int profileColor = enabled ? UserObject.getProfileColorId(self) : -1;
        return new org.json.JSONObject().put("local_premium", enabled)
                .put("status_document_id", status).put("status_until", until)
                .put("status_builtin_star", enabled && status == 0)
                .put("name_color", nameColor).put("profile_color", profileColor)
                .put("background_emoji_id", enabled ? Math.max(0, UserObject.getEmojiId(self)) : 0)
                .put("profile_background_emoji_id", enabled ? Math.max(0, UserObject.getProfileEmojiId(self)) : 0);
    }
}
