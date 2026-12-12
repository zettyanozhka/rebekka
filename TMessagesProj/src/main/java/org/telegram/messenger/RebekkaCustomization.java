package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.telegram.tgnet.TLRPC;

/** Device-local visual options. No RPCs, account writes, or privacy setting changes. */
public final class RebekkaCustomization {
    public static final int TITLE_REBEKKA = 0;
    public static final int TITLE_ACCOUNT = 1;
    public static final int FOLDERS_NAMES = 0, FOLDERS_ICONS = 1, FOLDERS_BOTH = 2;
    public static final int MENU_PROFILE = 0, MENU_STATUS = 1, MENU_ARCHIVE = 2,
            MENU_GROUP = 3, MENU_SECRET = 4, MENU_CHANNEL = 5, MENU_CONTACTS = 6,
            MENU_CALLS = 7, MENU_SAVED = 8, MENU_SETTINGS = 9, MENU_BROWSER = 10,
            MENU_QR = 11, MENU_GHOST = 12, MENU_EXIT = 13, MENU_COUNT = 14;
    private static final int DEFAULT_MENU_MASK = ((1 << MENU_COUNT) - 1)
            & ~(1 << MENU_SECRET) & ~(1 << MENU_CHANNEL) & ~(1 << MENU_EXIT);
    private static final String PREFS = "rebekka_customization";
    private static volatile boolean loaded;
    private static volatile int avatarRounding = 100;
    private static volatile boolean avatarCameraAnimation = true;
    private static volatile int titleMode;
    private static volatile boolean unifiedForums;
    private static volatile boolean hideStories;
    private static volatile boolean hideTitleStatus;
    private static volatile boolean displayGhostStatus;
    private static volatile boolean centerTitles;
    private static volatile boolean snow;
    private static volatile boolean drawerSnow;
    private static volatile boolean folderBadges = true;
    private static volatile boolean hideAllChats;
    private static volatile int folderTitleMode;
    private static volatile int menuMask = DEFAULT_MENU_MASK;

    private RebekkaCustomization() { }

    private static SharedPreferences preferences() {
        Context context = ApplicationLoader.applicationContext;
        return context == null ? null : context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static synchronized void load() {
        if (loaded) return;
        SharedPreferences p = preferences();
        if (p == null) return;
        avatarRounding = clampRounding(p.getInt("avatarRounding", 100));
        avatarCameraAnimation = p.getBoolean("avatarCameraAnimation", true);
        titleMode = p.getInt("titleMode", TITLE_REBEKKA) == TITLE_ACCOUNT ? TITLE_ACCOUNT : TITLE_REBEKKA;
        unifiedForums = p.getBoolean("unifiedForums", false);
        hideStories = p.getBoolean("hideStories", false);
        hideTitleStatus = p.getBoolean("hideTitleStatus", false);
        displayGhostStatus = p.getBoolean("displayGhostStatus", false);
        centerTitles = p.getBoolean("centerTitles", false);
        snow = p.getBoolean("snow", false);
        drawerSnow = p.getBoolean("drawerSnow", false);
        folderBadges = p.getBoolean("folderBadges", true);
        hideAllChats = p.getBoolean("hideAllChats", false);
        folderTitleMode = validFolderTitleMode(p.getInt("folderTitleMode", FOLDERS_NAMES));
        menuMask = p.getInt("menuMask", DEFAULT_MENU_MASK) & ((1 << MENU_COUNT) - 1);
        loaded = true;
    }

    private static synchronized void save() {
        SharedPreferences p = preferences();
        if (p == null) return;
        p.edit().putInt("avatarRounding", avatarRounding).putInt("titleMode", titleMode)
                .putBoolean("avatarCameraAnimation", avatarCameraAnimation)
                .putBoolean("unifiedForums", unifiedForums).putBoolean("hideStories", hideStories)
                .putBoolean("hideTitleStatus", hideTitleStatus).putBoolean("displayGhostStatus", displayGhostStatus).putBoolean("centerTitles", centerTitles)
                .putBoolean("snow", snow).putBoolean("drawerSnow", drawerSnow)
                .putBoolean("folderBadges", folderBadges).putBoolean("hideAllChats", hideAllChats)
                .putInt("folderTitleMode", folderTitleMode).putInt("menuMask", menuMask).apply();
    }

    public static int clampRounding(int percent) { return Math.max(0, Math.min(100, percent)); }
    public static int getAvatarRounding() { load(); return avatarRounding; }
    public static void setAvatarRounding(int percent) { load(); avatarRounding = clampRounding(percent); save(); }
    /** Enabled by default; preserve an explicitly stored on/off choice. */
    public static boolean avatarCameraAnimation() { load(); return avatarCameraAnimation; }
    public static void setAvatarCameraAnimation(boolean value) { load(); avatarCameraAnimation = value; save(); }
    public static boolean unifiedForums() { load(); return unifiedForums; }
    public static void setUnifiedForums(boolean value) { load(); unifiedForums = value; save(); }
    public static int getTitleMode() { load(); return titleMode; }
    public static void setTitleMode(int value) { load(); titleMode = value == TITLE_ACCOUNT ? TITLE_ACCOUNT : TITLE_REBEKKA; save(); }
    /** Retired option: the story drawer must always remain available by pulling down. */
    public static boolean hideStories() { return false; }
    /** Compatibility only. Keep the old stored value without making it affect presentation. */
    @Deprecated
    public static void setHideStories(boolean value) { load(); hideStories = value; save(); }
    public static boolean hideTitleStatus() { load(); return hideTitleStatus; }
    public static void setHideTitleStatus(boolean value) { load(); hideTitleStatus = value; save(); }
    public static boolean displayGhostStatus() { load(); return displayGhostStatus; }
    public static void setDisplayGhostStatus(boolean value) { load(); displayGhostStatus = value; save(); }
    public static boolean centerTitles() { load(); return centerTitles; }
    public static void setCenterTitles(boolean value) { load(); centerTitles = value; save(); }
    public static boolean snow() { load(); return snow; }
    public static void setSnow(boolean value) { load(); snow = value; save(); }
    public static boolean drawerSnow() { load(); return drawerSnow; }
    public static void setDrawerSnow(boolean value) { load(); drawerSnow = value; save(); }
    public static boolean folderBadges() { load(); return folderBadges; }
    public static void setFolderBadges(boolean value) { load(); folderBadges = value; save(); }
    public static boolean hideAllChats() { load(); return hideAllChats; }
    public static void setHideAllChats(boolean value) { load(); hideAllChats = value; save(); }
    private static int validFolderTitleMode(int value) { return value >= FOLDERS_NAMES && value <= FOLDERS_BOTH ? value : FOLDERS_NAMES; }
    public static int getFolderTitleMode() { load(); return folderTitleMode; }
    public static void setFolderTitleMode(int value) { load(); folderTitleMode = validFolderTitleMode(value); save(); }
    public static boolean menuItemVisible(int item) {
        load();
        return item >= 0 && item < MENU_COUNT && (menuMask & (1 << item)) != 0;
    }
    public static void setMenuItemVisible(int item, boolean visible) {
        if (item < 0 || item >= MENU_COUNT) return;
        load();
        menuMask = visible ? menuMask | (1 << item) : menuMask & ~(1 << item);
        save();
    }

    /** Never hide the only usable folder; locked premium folders do not count as usable. */
    public static boolean shouldHideAllChats(int unlockedCustomFolders, boolean editing) {
        return hideAllChats() && unlockedCustomFolders > 0 && !editing;
    }

    /** Preserve forum-specific shapes unless the user explicitly requests the same rounding. */
    public static float avatarRadius(float circleRadius, boolean forum, float forumRadius) {
        load();
        return forum && !unifiedForums ? forumRadius : Math.max(0, circleRadius) * avatarRounding / 100f;
    }

    /** Center where possible, but never place a title over the navigation/menu controls. */
    public static int centeredTitleLeft(int containerWidth, int titleWidth, int leftLimit, int rightLimit) {
        return Math.max(leftLimit, Math.min((containerWidth - titleWidth) / 2, rightLimit - titleWidth));
    }

    public static String getMainTitle(int currentAccount) {
        load();
        if (titleMode == TITLE_ACCOUNT) {
            TLRPC.User user = UserConfig.getInstance(currentAccount).getCurrentUser();
            if (user != null) {
                String name = ContactsController.formatName(user.first_name, user.last_name);
                if (!TextUtils.isEmpty(name)) return name;
            }
        }
        // Do not use the remotely replaceable AppName language-pack string here.
        return "Rebekka";
    }
}
