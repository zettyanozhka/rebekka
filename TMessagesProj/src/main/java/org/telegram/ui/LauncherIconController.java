package org.telegram.ui;

import android.content.ComponentName;
import android.content.Context;
import org.telegram.messenger.R;
import org.telegram.messenger.RebekkaIcons;

public class LauncherIconController {
    public static void tryFixLauncherIconIfNeeded() {
        RebekkaIcons.ensureSelectedIcon();
    }

    public static boolean isEnabled(LauncherIcon icon) {
        return RebekkaIcons.isEnabled(icon.ordinal());
    }

    public static boolean setIcon(LauncherIcon icon) {
        return RebekkaIcons.setSelectedIcon(icon.ordinal());
    }

    public enum LauncherIcon {
        DEFAULT("DefaultIcon", R.mipmap.rebekka_icon_01_background, R.mipmap.rebekka_icon_01_foreground, R.string.RebekkaIconInk),
        PAPER("Rebekka2Icon", R.mipmap.rebekka_icon_02_background, R.mipmap.rebekka_icon_02_foreground, R.string.RebekkaIconPaper),
        COBALT("Rebekka3Icon", R.mipmap.rebekka_icon_03_background, R.mipmap.rebekka_icon_03_foreground, R.string.RebekkaIconCobalt),
        SIGNAL("Rebekka4Icon", R.mipmap.rebekka_icon_04_background, R.mipmap.rebekka_icon_04_foreground, R.string.RebekkaIconSignal),
        ACID("Rebekka5Icon", R.mipmap.rebekka_icon_05_background, R.mipmap.rebekka_icon_05_foreground, R.string.RebekkaIconAcid),
        LILAC("Rebekka6Icon", R.mipmap.rebekka_icon_06_background, R.mipmap.rebekka_icon_06_foreground, R.string.RebekkaIconLilac),
        ROSE("Rebekka7Icon", R.mipmap.rebekka_icon_07_background, R.mipmap.rebekka_icon_07_foreground, R.string.RebekkaIconRose),
        TANGERINE("Rebekka8Icon", R.mipmap.rebekka_icon_08_background, R.mipmap.rebekka_icon_08_foreground, R.string.RebekkaIconTangerine),
        LAGOON("Rebekka9Icon", R.mipmap.rebekka_icon_09_background, R.mipmap.rebekka_icon_09_foreground, R.string.RebekkaIconLagoon),
        WINE("Rebekka10Icon", R.mipmap.rebekka_icon_10_background, R.mipmap.rebekka_icon_10_foreground, R.string.RebekkaIconWine),
        AURORA("Rebekka11Icon", R.mipmap.rebekka_icon_11_background, R.mipmap.rebekka_icon_11_foreground, R.string.RebekkaIconAurora),
        SUNSET("Rebekka12Icon", R.mipmap.rebekka_icon_12_background, R.mipmap.rebekka_icon_12_foreground, R.string.RebekkaIconSunset),
        CHROME("Rebekka13Icon", R.mipmap.rebekka_icon_13_background, R.mipmap.rebekka_icon_13_foreground, R.string.RebekkaIconChrome),
        GLASS("Rebekka14Icon", R.mipmap.rebekka_icon_14_background, R.mipmap.rebekka_icon_14_foreground, R.string.RebekkaIconGlass),
        CLAY("Rebekka15Icon", R.mipmap.rebekka_icon_15_background, R.mipmap.rebekka_icon_15_foreground, R.string.RebekkaIconClay),
        CANDY("Rebekka16Icon", R.mipmap.rebekka_icon_16_background, R.mipmap.rebekka_icon_16_foreground, R.string.RebekkaIconCandy),
        KEYLINE("Rebekka17Icon", R.mipmap.rebekka_icon_17_background, R.mipmap.rebekka_icon_17_foreground, R.string.RebekkaIconKeyline),
        SPLIT("Rebekka18Icon", R.mipmap.rebekka_icon_18_background, R.mipmap.rebekka_icon_18_foreground, R.string.RebekkaIconSplit),
        OFFSET("Rebekka19Icon", R.mipmap.rebekka_icon_19_background, R.mipmap.rebekka_icon_19_foreground, R.string.RebekkaIconOffset),
        MEDALLION("Rebekka20Icon", R.mipmap.rebekka_icon_20_background, R.mipmap.rebekka_icon_20_foreground, R.string.RebekkaIconMedallion);

        public final String key;
        public final int background;
        public final int foreground;
        public final int title;
        public final boolean premium;

        private ComponentName componentName;

        public ComponentName getComponentName(Context ctx) {
            if (componentName == null) {
                componentName = new ComponentName(ctx.getPackageName(), "org.telegram.messenger." + key);
            }
            return componentName;
        }

        LauncherIcon(String key, int background, int foreground, int title) {
            this(key, background, foreground, title, false);
        }

        LauncherIcon(String key, int background, int foreground, int title, boolean premium) {
            this.key = key;
            this.background = background;
            this.foreground = foreground;
            this.title = title;
            this.premium = premium;
        }
    }
}
