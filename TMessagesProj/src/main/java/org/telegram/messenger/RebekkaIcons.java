package org.telegram.messenger;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;

/** Approved Unbounded-r launcher icons. Local appearance only; no account/network state. */
public final class RebekkaIcons {
    private static final String PREFS = "rebekka_icons";
    private static final String SELECTED = "selected_icon";
    private static final String[] NAMES = {
            "Ink", "Paper", "Cobalt", "Signal", "Acid", "Lilac", "Rose", "Tangerine", "Lagoon", "Wine",
            "Aurora", "Sunset", "Chrome", "Glass", "Clay", "Candy", "Keyline", "Split", "Offset", "Medallion"
    };
    private static final int[] PREVIEWS = {
            R.drawable.rebekka_icon_01_preview, R.drawable.rebekka_icon_02_preview,
            R.drawable.rebekka_icon_03_preview, R.drawable.rebekka_icon_04_preview,
            R.drawable.rebekka_icon_05_preview, R.drawable.rebekka_icon_06_preview,
            R.drawable.rebekka_icon_07_preview, R.drawable.rebekka_icon_08_preview,
            R.drawable.rebekka_icon_09_preview, R.drawable.rebekka_icon_10_preview,
            R.drawable.rebekka_icon_11_preview, R.drawable.rebekka_icon_12_preview,
            R.drawable.rebekka_icon_13_preview, R.drawable.rebekka_icon_14_preview,
            R.drawable.rebekka_icon_15_preview, R.drawable.rebekka_icon_16_preview,
            R.drawable.rebekka_icon_17_preview, R.drawable.rebekka_icon_18_preview,
            R.drawable.rebekka_icon_19_preview, R.drawable.rebekka_icon_20_preview
    };
    private static final String[] LEGACY_ALIASES = {"VintageIcon", "AquaIcon", "PremiumIcon", "TurboIcon", "NoxIcon"};

    private RebekkaIcons() { }

    public static int getCount() {
        return NAMES.length;
    }

    public static String getName(int index) {
        return NAMES[checkIndex(index)];
    }

    public static String[] getNames() {
        return NAMES.clone();
    }

    public static int getSelectedIndex() {
        Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return 0;
        }
        int selected = preferences(context).getInt(SELECTED, 0);
        return selected >= 0 && selected < getCount() ? selected : 0;
    }

    public static String getSelectedName() {
        return getName(getSelectedIndex());
    }

    public static int getDrawableResource(int index) {
        return PREVIEWS[checkIndex(index)];
    }

    public static Drawable getDrawable(Context context) {
        return getDrawable(context, getSelectedIndex());
    }

    public static Drawable getDrawable(Context context, int index) {
        // This exact approved variant is also the banner/picker preview. It is not theme-tinted.
        return ContextCompat.getDrawable(context, getDrawableResource(index));
    }

    public static ComponentName getComponentName(Context context, int index) {
        checkIndex(index);
        String key = index == 0 ? "DefaultIcon" : "Rebekka" + (index + 1) + "Icon";
        return new ComponentName(context.getPackageName(), "org.telegram.messenger." + key);
    }

    public static boolean isEnabled(int index) {
        Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return index == 0;
        }
        int state = context.getPackageManager().getComponentEnabledSetting(getComponentName(context, index));
        return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                || state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && index == 0;
    }

    /** Reconciles restored preferences and disables obsolete aliases after an app upgrade. */
    public static synchronized void ensureSelectedIcon() {
        Context context = ApplicationLoader.applicationContext;
        if (context != null) {
            applyComponents(context, getSelectedIndex());
        }
    }

    /** Returns false if Android rejected the change. Never deliberately kills/restarts the app. */
    public static synchronized boolean setSelectedIcon(int index) {
        checkIndex(index);
        Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return false;
        }
        int previous = getSelectedIndex();
        if (!applyComponents(context, index)) {
            return false;
        }
        if (!preferences(context).edit().putInt(SELECTED, index).commit()) {
            applyComponents(context, previous);
            return false;
        }
        return true;
    }

    private static boolean applyComponents(Context context, int selected) {
        PackageManager pm = context.getPackageManager();
        ArrayList<ComponentName> components = new ArrayList<>();
        for (int i = 0; i < getCount(); i++) {
            components.add(getComponentName(context, i));
        }
        for (String alias : LEGACY_ALIASES) {
            components.add(new ComponentName(context.getPackageName(), "org.telegram.messenger." + alias));
        }
        int[] previousStates = new int[components.size()];
        for (int i = 0; i < components.size(); i++) {
            previousStates[i] = pm.getComponentEnabledSetting(components.get(i));
        }
        try {
            // Enable the new entry first, avoiding a window with no launcher entry at all.
            setState(pm, components.get(selected), PackageManager.COMPONENT_ENABLED_STATE_ENABLED);
            for (int i = 0; i < components.size(); i++) {
                if (i != selected) {
                    setState(pm, components.get(i), PackageManager.COMPONENT_ENABLED_STATE_DISABLED);
                }
            }
            return true;
        } catch (RuntimeException error) {
            FileLog.e(error);
            // Best-effort rollback, restoring enabled/default entries before disabling anything.
            for (int pass = 0; pass < 2; pass++) {
                for (int i = 0; i < components.size(); i++) {
                    boolean wasEnabled = previousStates[i] == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            || i == 0 && previousStates[i] == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
                    if ((pass == 0) != wasEnabled) {
                        continue;
                    }
                    try {
                        setState(pm, components.get(i), previousStates[i]);
                    } catch (RuntimeException rollbackError) {
                        FileLog.e(rollbackError);
                    }
                }
            }
            return false;
        }
    }

    private static void setState(PackageManager pm, ComponentName component, int state) {
        if (pm.getComponentEnabledSetting(component) != state) {
            pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP);
        }
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static int checkIndex(int index) {
        if (index < 0 || index >= NAMES.length) {
            throw new IllegalArgumentException("Unknown Rebekka icon: " + index);
        }
        return index;
    }
}
