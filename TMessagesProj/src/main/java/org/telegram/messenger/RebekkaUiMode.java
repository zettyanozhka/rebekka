package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;

import org.telegram.ui.LaunchActivity;

/**
 * Navigation mode, deliberately independent from RebekkaAppearance's color/font design.
 * Old UI uses the classic sliding account drawer, solid toolbar/folder strip and inline search
 * instead of the idle modern search row/bottom main tabs. It is not an old MTProto engine.
 * Changing the preference never switches accounts or restarts a connection.
 */
public final class RebekkaUiMode {
    private static final String PREFS = "rebekka_ui_mode";
    private static final String OLD_UI = "old_ui";
    private static volatile boolean loaded;
    private static volatile boolean oldUi;

    private RebekkaUiMode() { }

    private static SharedPreferences preferences() {
        Context context = ApplicationLoader.applicationContext;
        return context == null ? null : context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static void ensureLoaded() {
        if (loaded) return;
        synchronized (RebekkaUiMode.class) {
            if (loaded) return;
            SharedPreferences prefs = preferences();
            if (prefs == null) return;
            oldUi = prefs.getBoolean(OLD_UI, false);
            loaded = true;
        }
    }

    public static boolean isOldUi() {
        ensureLoaded();
        return oldUi;
    }

    /** Persists the requested mode. Existing roots keep their mode until apply or next launch. */
    public static void setOldUi(boolean value) {
        ensureLoaded();
        oldUi = value;
        SharedPreferences prefs = preferences();
        if (prefs != null) {
            prefs.edit().putBoolean(OLD_UI, value).apply();
        }
    }

    /**
     * Call only after the user confirms rebuilding navigation, on the UI thread.
     * The caller may then close its settings fragment; unrelated panels/deep links remain intact.
     * No process kill, account logout, Activity restart or network restart is performed.
     */
    public static boolean apply(LaunchActivity activity) {
        if (activity == null || activity.isFinishing() || Looper.myLooper() != Looper.getMainLooper()) {
            return false;
        }
        return activity.rebuildRebekkaUiMode();
    }
}
