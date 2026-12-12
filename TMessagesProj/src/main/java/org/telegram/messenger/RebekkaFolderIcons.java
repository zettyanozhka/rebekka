package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

/** Cache of actual server folder emoticons, scoped to account owner; not generated icons. */
public final class RebekkaFolderIcons {
    private RebekkaFolderIcons() { }
    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("rebekka_folder_icons", Context.MODE_PRIVATE);
    }
    private static String key(int account, int id) {
        return account + ":" + UserConfig.getInstance(account).getClientUserId() + ":" + id;
    }
    public static String get(int account, int id) { return prefs().getString(key(account, id), ""); }
    public static void remember(int account, int id, String icon) {
        SharedPreferences.Editor editor = prefs().edit();
        if (icon == null || icon.isEmpty()) editor.remove(key(account, id));
        else editor.putString(key(account, id), icon.length() > 64 ? icon.substring(0, 64) : icon);
        editor.apply();
    }
}
