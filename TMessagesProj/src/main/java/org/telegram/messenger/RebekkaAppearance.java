package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.TextPaint;
import android.util.AtomicFile;
import android.util.SparseIntArray;
import android.widget.TextView;

import org.telegram.messenger.rebekka.color.RebekkaMaterialPalette;
import org.telegram.ui.ActionBar.Theme;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Appearance only: this class never touches accounts, connection/proxy settings or the network.
 * Material colors use Google's unmodified HCT solver and TonalPalette, with the normal-contrast
 * Material 3 Tonal Spot (2021) role tones used by the approved design prototype.
 */
public final class RebekkaAppearance {
    public static final int THEME_SYSTEM = 0;
    public static final int THEME_LIGHT = 1;
    public static final int THEME_DARK = 2;
    public static final String FONT_UNBOUNDED = "unbounded";
    public static final String FONT_ROBOTO = "roboto";
    public static final String FONT_SYSTEM = "system";
    public static final String FONT_CUSTOM = "custom";
    private static final int MAX_FONT_BYTES = 5 * 1024 * 1024;
    private static final String PREFS = "rebekka_appearance";
    private static volatile boolean loaded;
    private static volatile boolean material3;
    private static volatile int seed = 0xff6750a4;
    private static volatile int themeMode;
    // Theme is the source of truth after initialization. Keep a primitive snapshot instead
    // of calling back into Theme from isDark(): Theme builds these palettes while loading.
    private static volatile boolean telegramThemeKnown;
    private static volatile boolean telegramThemeDark;
    private static volatile float textScale = 1f;
    private static volatile boolean compact;
    private static volatile boolean animations = true;
    private static volatile String md3Font = FONT_UNBOUNDED;
    private static volatile String telegramFont = FONT_ROBOTO;
    private static volatile String customFontName = "";
    private static final Map<String, Typeface> faces = new HashMap<>();
    // A face can outlive the selection cache in a recycled View or Canvas
    // drawable. Keep its UI style weakly, so a font change preserves weight
    // without treating an unrelated editor/book/icon font as ordinary UI.
    private static final WeakHashMap<Typeface, Integer> uiFaceStyles = new WeakHashMap<>();
    private static final Map<Typeface, Integer> systemUiFaceStyles = createSystemUiFaceStyles();
    private static final WeakHashMap<Typeface, Boolean> protectedFaces = new WeakHashMap<>();
    private static final Typeface[] protectedSystemFaces = {
            Typeface.MONOSPACE, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD),
            Typeface.create(Typeface.MONOSPACE, Typeface.ITALIC), Typeface.create(Typeface.MONOSPACE, Typeface.BOLD_ITALIC),
            Typeface.SERIF, Typeface.create(Typeface.SERIF, Typeface.BOLD),
            Typeface.create(Typeface.SERIF, Typeface.ITALIC), Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
    };
    private static volatile Palette palette;
    private static boolean refreshing;
    private static Field[] paintFields;
    private static final Object sharedPaintLock = new Object();

    private RebekkaAppearance() { }

    private static SharedPreferences preferences() {
        Context context = ApplicationLoader.applicationContext;
        return context == null ? null : context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static void ensureLoaded() {
        if (loaded) return;
        synchronized (RebekkaAppearance.class) {
            if (loaded) return;
            SharedPreferences prefs = preferences();
            if (prefs == null) return;
            // Fresh installations use ordinary Telegram styling. An explicitly
            // saved Material 3 choice remains intact when upgrading.
            material3 = prefs.getBoolean("material3", false);
            seed = prefs.getInt("seed", 0xff6750a4) | 0xff000000;
            themeMode = Math.max(0, Math.min(2, prefs.getInt("themeMode", THEME_SYSTEM)));
            textScale = clampScale(prefs.getFloat("textScale", 1f));
            compact = prefs.getBoolean("compact", false);
            animations = prefs.getBoolean("animations", true);
            md3Font = validFont(prefs.getString("md3Font", FONT_UNBOUNDED), FONT_UNBOUNDED);
            telegramFont = validFont(prefs.getString("telegramFont", FONT_ROBOTO), FONT_ROBOTO);
            customFontName = prefs.getString("customFontName", "");
            // Recover a previous valid font if the process was interrupted during an atomic import.
            AtomicFile font = new AtomicFile(customFontFile());
            try (InputStream recovered = font.openRead()) { /* opening restores AtomicFile's backup */ }
            catch (IOException ignored) { /* no custom font has been imported yet */ }
            loaded = true;
        }
    }

    private static String validFont(String name, String fallback) {
        return FONT_UNBOUNDED.equals(name) || FONT_ROBOTO.equals(name) || FONT_SYSTEM.equals(name)
                || FONT_CUSTOM.equals(name) ? name : fallback;
    }

    private static float clampScale(float value) {
        return Float.isNaN(value) || Float.isInfinite(value) ? 1f : Math.max(.85f, Math.min(1.2f, value));
    }

    private static void save() {
        SharedPreferences prefs = preferences();
        if (prefs != null) {
            prefs.edit().putBoolean("material3", material3).putInt("seed", seed)
                    .putInt("themeMode", themeMode).putFloat("textScale", textScale)
                    .putBoolean("compact", compact).putBoolean("animations", animations)
                    .putString("md3Font", md3Font).putString("telegramFont", telegramFont)
                    .putString("customFontName", customFontName).apply();
        }
    }

    public static boolean isMaterial3() { ensureLoaded(); return material3; }
    public static void setMaterial3(boolean value) { ensureLoaded(); material3 = value; invalidateFonts(); save(); }
    public static int getSeedColor() { ensureLoaded(); return seed; }
    public static void setSeedColor(int color) { ensureLoaded(); seed = color | 0xff000000; palette = null; save(); }
    public static int getThemeMode() {
        ensureLoaded();
        if (!telegramThemeKnown) return themeMode;
        return Theme.selectedAutoNightType == Theme.AUTO_NIGHT_TYPE_NONE
                ? (telegramThemeDark ? THEME_DARK : THEME_LIGHT) : THEME_SYSTEM;
    }

    /** Both settings screens now write Telegram's existing theme/auto-night preferences. */
    public static void setThemeMode(int mode) {
        ensureLoaded();
        final int selected = Math.max(THEME_SYSTEM, Math.min(THEME_DARK, mode));
        if (Looper.myLooper() != Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread(() -> setThemeMode(selected));
            return;
        }
        themeMode = selected;
        save();
        Theme.selectedAutoNightType = selected == THEME_SYSTEM
                ? Theme.AUTO_NIGHT_TYPE_SYSTEM : Theme.AUTO_NIGHT_TYPE_NONE;
        Theme.saveAutoNightThemeConfig();
        Theme.cancelAutoNightThemeCallbacks();
        if (selected == THEME_SYSTEM) {
            Theme.checkAutoNightThemeConditions(true);
            return;
        }
        boolean dark = selected == THEME_DARK;
        Theme.ThemeInfo target = Theme.getActiveTheme();
        if (target == null || target.isDark() != dark) {
            target = dark ? Theme.getCurrentNightTheme() : Theme.getCurrentTheme();
            if (target == null || target.isDark() != dark) {
                target = Theme.getTheme(dark ? "Dark Blue" : "Blue");
            }
        }
        // A manual dark theme is also a valid day theme with auto-night disabled. Persist
        // it normally so restart cannot restore an older, conflicting Rebekka selector.
        if (target != null) {
            MessagesController.getGlobalMainSettings().edit().putString("theme", target.getKey()).apply();
            // Rebekka appearance remains local; save=true also installs the theme on the
            // Telegram account. The standard local preference is sufficient for restart.
            Theme.applyTheme(target, false, false);
        }
    }

    /** Called only by Theme's loader, without invoking Theme from this initialization path. */
    public static int getLegacyThemeModeForMigration() {
        SharedPreferences prefs = preferences();
        if (prefs == null || prefs.getBoolean("telegram_theme_sync_v1", false)
                || !prefs.contains("themeMode")) return -1;
        return Math.max(THEME_SYSTEM, Math.min(THEME_DARK, prefs.getInt("themeMode", THEME_SYSTEM)));
    }

    public static void markThemeSelectionMigrated() {
        SharedPreferences prefs = preferences();
        if (prefs != null && !prefs.getBoolean("telegram_theme_sync_v1", false)) {
            prefs.edit().putBoolean("telegram_theme_sync_v1", true).commit();
        }
    }

    /** Synchronize Material roles before Theme refreshes any paints or notifies views. */
    public static void onTelegramThemeChanged(boolean dark) {
        if (!telegramThemeKnown || telegramThemeDark != dark) palette = null;
        telegramThemeDark = dark;
        telegramThemeKnown = true;
    }
    public static float getTextScale() { ensureLoaded(); return textScale; }
    public static void setTextScale(float value) { ensureLoaded(); textScale = clampScale(value); save(); }
    /** Apply at the original size setter, never to an already-scaled Paint value. */
    public static float scaleTextSize(float pixels) { return pixels * getTextScale(); }
    public static boolean isCompact() { ensureLoaded(); return compact; }
    public static void setCompact(boolean value) { ensureLoaded(); compact = value; save(); }
    public static boolean isAnimationEnabled() { ensureLoaded(); return animations; }
    public static void setAnimationEnabled(boolean value) { ensureLoaded(); animations = value; save(); }
    public static String getCustomFontName() { ensureLoaded(); return customFontName == null ? "" : customFontName; }

    /** Each design remembers its own font, so ordinary Telegram really defaults to ordinary Roboto. */
    public static String getFont() {
        ensureLoaded();
        String font = material3 ? md3Font : telegramFont;
        if (FONT_CUSTOM.equals(font) && !customFontFile().isFile()) {
            return material3 ? FONT_UNBOUNDED : FONT_ROBOTO;
        }
        return font;
    }

    public static void setFont(String font) {
        ensureLoaded();
        font = validFont(font, material3 ? FONT_UNBOUNDED : FONT_ROBOTO);
        if (material3) md3Font = font; else telegramFont = font;
        invalidateFonts();
        save();
    }

    /** Does not call Theme: safe while Theme's static resources are being initialized. */
    public static boolean isDark() {
        ensureLoaded();
        if (telegramThemeKnown) return telegramThemeDark;
        if (themeMode == THEME_DARK) return true;
        if (themeMode == THEME_LIGHT) return false;
        Context context = ApplicationLoader.applicationContext;
        return context != null && (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private static File customFontFile() {
        Context context = ApplicationLoader.applicationContext;
        return new File(context == null ? new File(".") : context.getFilesDir(), "rebekka-font.ttf");
    }

    private static void invalidateFonts() {
        synchronized (faces) { faces.clear(); }
        AndroidUtilities.clearTypefaceCache();
    }

    /** Local Storage Access Framework import; no server upload and no access to arbitrary paths. */
    public static String importFont(Context context, Uri uri) throws IOException {
        if (context == null || uri == null) throw new IOException("Файл не выбран");
        String displayName = null;
        long declaredSize = -1;
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (nameColumn >= 0 && !cursor.isNull(nameColumn)) displayName = cursor.getString(nameColumn);
                if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) declaredSize = cursor.getLong(sizeColumn);
            }
        } catch (RuntimeException exception) {
            throw new IOException("Не удалось открыть выбранный файл", exception);
        }
        if (displayName == null) displayName = uri.getLastPathSegment();
        if (displayName == null || !(displayName.toLowerCase(Locale.ROOT).endsWith(".ttf")
                || displayName.toLowerCase(Locale.ROOT).endsWith(".otf"))) {
            throw new IOException("Выбери шрифт .TTF или .OTF");
        }
        if (declaredSize > MAX_FONT_BYTES) throw new IOException("Шрифт должен быть не больше 5 МБ");
        File destination = new File(context.getFilesDir(), "rebekka-font.ttf");
        AtomicFile atomic = new AtomicFile(destination);
        File staged = File.createTempFile("rebekka-font-", ".tmp", context.getCacheDir());
        FileOutputStream output = null;
        boolean atomicPhase = false;
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Не удалось прочитать шрифт");
            byte[] signature = new byte[4];
            int count = 0;
            while (count < signature.length) {
                int read = input.read(signature, count, signature.length - count);
                if (read < 0) throw new IOException("Файл шрифта повреждён");
                count += read;
            }
            int sfnt = ((signature[0] & 255) << 24) | ((signature[1] & 255) << 16)
                    | ((signature[2] & 255) << 8) | (signature[3] & 255);
            if (sfnt != 0x00010000 && sfnt != 0x4f54544f && sfnt != 0x74727565) {
                throw new IOException("Это не поддерживаемый TTF/OTF-шрифт");
            }
            output = new FileOutputStream(staged);
            output.write(signature);
            byte[] buffer = new byte[16384];
            int total = signature.length;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > MAX_FONT_BYTES) throw new IOException("Шрифт должен быть не больше 5 МБ");
                output.write(buffer, 0, read);
            }
            if (total < 12) throw new IOException("Файл шрифта повреждён");
            output.flush();
            output.getFD().sync();
            output.close();
            output = null;
            // Validate a separate file first: Android's AtomicFile writes either .new or .bak
            // internally depending on API level, neither of which should be parsed by name.
            org.telegram.messenger.rebekka.RebekkaFontValidator.validate(staged);
            Typeface.createFromFile(staged);
            try (FileInputStream validated = new FileInputStream(staged)) {
                atomicPhase = true;
                output = atomic.startWrite();
                while ((read = validated.read(buffer)) != -1) output.write(buffer, 0, read);
                atomic.finishWrite(output);
                output = null;
            }
        } catch (Exception exception) {
            if (output != null) {
                if (atomicPhase) atomic.failWrite(output);
                else try { output.close(); } catch (IOException ignored) { }
            }
            if (exception instanceof IOException) throw (IOException) exception;
            throw new IOException("Не получилось загрузить этот шрифт", exception);
        } finally {
            if (staged.exists() && !staged.delete()) staged.deleteOnExit();
        }
        ensureLoaded();
        customFontName = displayName.replaceAll("[\\p{Cntrl}]", "");
        if (customFontName.length() > 96) customFontName = customFontName.substring(0, 96);
        setFont(FONT_CUSTOM);
        return customFontName;
    }

    public static Typeface getTypefaceForStyle(int style) {
        final String font = getFont();
        style &= Typeface.BOLD_ITALIC;
        String key = font + ':' + style;
        synchronized (faces) {
            Typeface existing = faces.get(key);
            if (existing != null) return existing;
            Typeface result;
            try {
                Context context = ApplicationLoader.applicationContext;
                if (FONT_UNBOUNDED.equals(font) && context != null) {
                    String path = (style & Typeface.BOLD) != 0 ? "fonts/rebekka-unbounded-medium.ttf"
                            : "fonts/rebekka-unbounded-regular.ttf";
                    result = Typeface.createFromAsset(context.getAssets(), path);
                    if ((style & Typeface.ITALIC) != 0) result = Typeface.create(result, Typeface.ITALIC);
                } else if (FONT_ROBOTO.equals(font) && context != null) {
                    // "Roboto" is an app font, not the OEM's sans-serif alias.
                    // Both navigation designs must resolve the same family.
                    result = Typeface.createFromAsset(context.getAssets(), (style & Typeface.BOLD) != 0
                            ? "fonts/rebekka-roboto-medium.ttf" : "fonts/rebekka-roboto-regular.ttf");
                    if ((style & Typeface.ITALIC) != 0) result = Typeface.create(result, Typeface.ITALIC);
                } else if (FONT_CUSTOM.equals(font) && customFontFile().isFile()) {
                    result = Typeface.create(Typeface.createFromFile(customFontFile()), style);
                } else {
                    result = Typeface.create(FONT_SYSTEM.equals(font) ? (String) null : "sans-serif", style);
                }
            } catch (RuntimeException exception) {
                result = Typeface.create("sans-serif", style);
            }
            synchronized (uiFaceStyles) { uiFaceStyles.put(result, style); }
            faces.put(key, result);
            return result;
        }
    }

    /** Returns null for icon, mathematical, book and monospaced assets, which must remain untouched. */
    public static Typeface getTypefaceForAsset(String assetPath) {
        if (assetPath == null) return null;
        String path = assetPath.toLowerCase(Locale.ROOT);
        if (!path.matches("fonts/r(medium|bold|extrabold|italic|mediumitalic|regular|condensedbold)\\.ttf")) return null;
        int style = path.contains("medium") || path.contains("bold") ? Typeface.BOLD : Typeface.NORMAL;
        if (path.contains("italic")) style |= Typeface.ITALIC;
        return getTypefaceForStyle(style);
    }

    /** Remember specialized asset fonts so a later native view traversal cannot replace them. */
    public static void registerTypefaceAsset(String assetPath, Typeface typeface) {
        if (typeface == null || assetPath == null) return;
        String path = assetPath.toLowerCase(Locale.ROOT);
        if (path.startsWith("fonts/rebekka-unbounded-")) return;
        if (path.matches("fonts/r(medium|bold|extrabold|italic|mediumitalic|regular|condensedbold)\\.ttf")) {
            int style = path.contains("medium") || path.contains("bold") ? Typeface.BOLD : Typeface.NORMAL;
            if (path.contains("italic")) style |= Typeface.ITALIC;
            synchronized (uiFaceStyles) { uiFaceStyles.put(typeface, style); }
            return;
        }
        synchronized (protectedFaces) { protectedFaces.put(typeface, Boolean.TRUE); }
    }

    public static boolean isProtectedTypeface(Typeface typeface) {
        if (typeface == null) return false;
        for (Typeface special : protectedSystemFaces) if (typeface.equals(special)) return true;
        synchronized (protectedFaces) { return protectedFaces.containsKey(typeface); }
    }

    public static void applyTypeface(TextView view) {
        if (view == null) return;
        Typeface current = view.getTypeface();
        Typeface resolved = resolveUiTypeface(current);
        if (current != resolved && (resolved == null || !resolved.equals(current))) view.setTypeface(resolved);
    }

    /** Resolve ordinary UI typography only; unknown explicit families remain meaningful. */
    public static Typeface resolveUiTypeface(Typeface face) {
        if (isProtectedTypeface(face)) return face;
        Integer style = null;
        if (face == null) style = Typeface.NORMAL;
        else {
            synchronized (uiFaceStyles) { style = uiFaceStyles.get(face); }
            if (style == null) style = systemUiFaceStyles.get(face);
        }
        return style == null ? face : getTypefaceForStyle(style);
    }

    private static Map<Typeface, Integer> createSystemUiFaceStyles() {
        Map<Typeface, Integer> result = new HashMap<>();
        for (String family : new String[]{null, "sans-serif", "sans-serif-thin", "sans-serif-light",
                "sans-serif-condensed", "sans-serif-condensed-light", "sans-serif-medium",
                "sans-serif-condensed-medium", "sans-serif-black"}) {
            for (int style = Typeface.NORMAL; style <= Typeface.BOLD_ITALIC; style++) {
                Typeface face = Typeface.create(family, style);
                int uiStyle = style;
                if (family != null && (family.endsWith("medium") || family.endsWith("black"))) uiStyle |= Typeface.BOLD;
                // Some Android builds alias unsupported families to default.
                // Do not let a later medium-family alias turn normal text bold.
                if (!result.containsKey(face)) result.put(face, uiStyle);
            }
        }
        // AndroidUtilities.bold() can use the API 28 system-weight overload,
        // whose 500-weight face still reports NORMAL through getStyle().
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            for (int weight = 100; weight <= 900; weight += 100) {
                for (boolean italic : new boolean[]{false, true}) {
                    Typeface face = Typeface.create((Typeface) null, weight, italic);
                    int style = (weight >= 500 ? Typeface.BOLD : Typeface.NORMAL) | (italic ? Typeface.ITALIC : 0);
                    if (!result.containsKey(face)) result.put(face, style);
                }
            }
        }
        return result;
    }

    /** Covers shared Canvas typefaces; sizes are scaled once at their original Theme setters. */
    public static void applySharedPaints() {
        synchronized (sharedPaintLock) {
            if (paintFields == null) {
                java.util.ArrayList<Field> fields = new java.util.ArrayList<>();
                for (Field field : Theme.class.getFields()) {
                    if (!Modifier.isStatic(field.getModifiers())) continue;
                    String name = field.getName().toLowerCase(Locale.ROOT);
                    if (name.contains("code") || name.contains("emoji")) continue;
                    if (field.getType() == TextPaint.class || field.getType() == TextPaint[].class) fields.add(field);
                }
                paintFields = fields.toArray(new Field[0]);
            }
            for (Field field : paintFields) {
                try {
                    Object value = field.get(null);
                    if (value instanceof TextPaint) stylePaint((TextPaint) value);
                    else if (value instanceof TextPaint[]) for (TextPaint paint : (TextPaint[]) value) stylePaint(paint);
                } catch (IllegalAccessException ignored) { }
            }
        }
    }

    private static void stylePaint(TextPaint paint) {
        if (paint == null) return;
        Typeface current = paint.getTypeface();
        Typeface resolved = resolveUiTypeface(current);
        if (current != resolved && (resolved == null || !resolved.equals(current))) paint.setTypeface(resolved);
    }

    /** Call on the UI thread, then rebuild fragments. Never replace a normal Telegram theme. */
    public static void refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread(RebekkaAppearance::refresh);
            return;
        }
        if (refreshing || ApplicationLoader.applicationContext == null) return;
        refreshing = true;
        try {
            invalidateFonts();
            palette = null;
            Theme.ThemeInfo active = Theme.getActiveTheme();
            if (active != null) Theme.refreshThemeColors();
            Theme.reloadAllResources(ApplicationLoader.applicationContext);
            applySharedPaints();
        } finally {
            refreshing = false;
        }
    }

    private static Palette getPalette() {
        int color = getSeedColor();
        boolean dark = isDark();
        Palette value = palette;
        if (value == null || value.seed != color || value.dark != dark) {
            synchronized (RebekkaAppearance.class) {
                value = palette;
                if (value == null || value.seed != color || value.dark != dark) palette = value = new Palette(color, dark);
            }
        }
        return value;
    }

    /** Semantic M3 roles are also used by the new native settings and call controls. */
    public static int getRoleColor(String role) { return getPalette().role(role); }
    public static int getColor(String role) { return getRoleColor(role); }

    public static Integer resolveThemeColor(int key) {
        if (!isMaterial3()) return null;
        SparseIntArray colors = getPalette().themeColors;
        int index = colors.indexOfKey(key);
        return index < 0 ? null : colors.valueAt(index);
    }

    public static void applyThemeColors(SparseIntArray colors) {
        if (!isMaterial3() || colors == null) return;
        SparseIntArray overrides = getPalette().themeColors;
        for (int i = 0; i < overrides.size(); i++) colors.put(overrides.keyAt(i), overrides.valueAt(i));
    }

    private static int alpha(int color, int alpha) { return (color & 0x00ffffff) | (alpha << 24); }

    private static final class Palette {
        final int seed;
        final boolean dark;
        final Map<String, Integer> roles;
        final SparseIntArray themeColors = new SparseIntArray();

        Palette(int seed, boolean dark) {
            this.seed = seed;
            this.dark = dark;
            roles = RebekkaMaterialPalette.createRoles(seed, dark);
            // Use the stable Java role names. Some legacy .attheme serialization names differ
            // (listSelectorSDK21, key_graySectionText, gradient aliases) or are absent entirely.
            for (Field field : Theme.class.getFields()) {
                if (field.getType() != int.class || !Modifier.isStatic(field.getModifiers())
                        || !field.getName().startsWith("key_")) continue;
                Integer value = map(field.getName().substring(4));
                if (value != null) {
                    try { themeColors.put(field.getInt(null), value); } catch (IllegalAccessException ignored) { }
                }
            }
        }

        int role(String name) {
            // Both native M3 names and approved-prototype token names are supported.
            if ("bg".equals(name)) name = "surface";
            else if ("text".equals(name)) name = "onSurface";
            else if ("muted".equals(name)) name = "onSurfaceVariant";
            else if ("low".equals(name)) name = "surfaceContainerLow";
            else if ("container".equals(name)) name = "surfaceContainer";
            else if ("high".equals(name)) name = "surfaceContainerHigh";
            else if ("input".equals(name)) name = "surfaceContainerHighest";
            else if ("on-primary".equals(name)) name = "onPrimary";
            else if ("primary-container".equals(name)) name = "primaryContainer";
            else if ("on-container".equals(name)) name = "onPrimaryContainer";
            else if ("secondary-container".equals(name)) name = "secondaryContainer";
            Integer value = roles.get(name);
            return value == null ? roles.get("onSurface") : value;
        }

        private Integer map(String name) {
            if (name == null) return null;
            int text = role("onSurface"), muted = role("onSurfaceVariant"), accent = role("primary");
            int surface = role("surface"), low = role("surfaceContainerLow"), card = role("surfaceContainerLowest");
            int high = role("surfaceContainerHigh"), input = role("surfaceContainerHighest"), outline = role("outlineVariant");
            int selected = role("secondaryContainer"), onSelected = role("onSecondaryContainer");
            int bubble = role("primaryContainer"), onBubble = role("onPrimaryContainer");
            switch (name) {
                case "windowBackgroundWhite": case "dialogBackground": case "chats_menuBackground":
                case "actionBarDefaultSubmenuBackground": case "chat_inBubble": return card;
                // Wallpapers are native user/theme content, not Material chrome.
                // Inserting a solid background here also masks embedded/link images
                // in Theme.createBackgroundDrawable before they can be decoded.
                case "windowBackgroundGray": case "dialogBackgroundGray": return surface;
                case "graySection": case "dialogGiftsBackground": case "inappPlayerBackground":
                case "chat_emojiPanelBackground": case "chat_attachPhotoBackground": return low;
                case "actionBarDefault": case "actionBarDefaultArchived": case "actionBarBrowser":
                case "chats_menuTopBackground": case "chats_menuTopBackgroundCats": return surface;
                case "actionBarActionModeDefault": case "actionBarActionModeDefaultTop": return selected;
                case "chat_messagePanelBackground": case "chat_messagePanelShadow":
                case "dialogSearchBackground": case "chat_emojiSearchBackground": return input;
                case "chat_messagePanelHint": case "chat_messagePanelIcons": case "chat_messagePanelVoicePressed":
                case "dialogSearchHint": case "dialogSearchIcon": case "chat_emojiSearchIcon":
                case "chat_emojiPanelEmptyText": case "chat_emojiPanelIcon":
                case "chat_emojiPanelTrendingDescription": case "chat_emojiPanelStickerSetNameIcon": return muted;
                case "chat_messagePanelText": case "chat_emojiPanelTrendingTitle":
                case "chat_emojiPanelStickerSetName": case "dialogSearchText": case "chats_name":
                case "chats_nameArchived": case "chats_nameMessage": case "chats_nameMessage_threeLines":
                case "chats_nameMessageArchived": case "chats_nameMessageArchived_threeLines":
                case "chats_menuName": case "chats_menuItemText": case "windowBackgroundWhiteBlackText":
                case "dialogTextBlack": case "actionBarDefaultTitle": case "actionBarDefaultSearch":
                case "actionBarDefaultArchivedTitle": case "actionBarDefaultArchivedSearch":
                case "actionBarDefaultSubmenuItem": case "inappPlayerTitle": return text;
                case "actionBarDefaultIcon": case "actionBarDefaultArchivedIcon":
                case "actionBarDefaultSubmenuItemIcon": case "chats_menuItemIcon": return muted;
                case "actionBarActionModeDefaultIcon": return onSelected;
                case "actionBarDefaultSubtitle": case "actionBarDefaultSearchPlaceholder":
                case "actionBarDefaultArchivedSearchPlaceholder": case "actionBarTabUnactiveText":
                case "chats_message": case "chats_messageArchived": case "chats_message_threeLines":
                case "chats_date": case "chats_date_bold": case "chats_attachMessage": case "chats_pinnedIcon":
                case "chats_muteIcon": case "chats_sentClock": case "chats_menuPhone": case "chats_menuPhoneCats":
                case "emptyListPlaceholder": case "graySectionText": case "dialogTextHint": case "dialogIcon":
                case "dialogEmptyImage": case "dialogEmptyText": case "inappPlayerPerformer": return muted;
                case "chats_actionBackground": case "dialogFloatingButton": return bubble;
                case "chats_actionIcon": case "dialogFloatingIcon": return onBubble;
                case "chats_actionPressedBackground": case "dialogFloatingButtonPressed": return selected;
                case "featuredStickers_addButton": return accent;
                case "featuredStickers_addButtonPressed": return role("primaryContainer");
                case "featuredStickers_buttonText": return role("onPrimary");
                case "buttonNeutral": return selected;
                case "buttonNeutralText": return onSelected;
                case "chats_unreadCounter": case "chats_tabUnreadActiveBackground":
                case "dialogCheckboxSquareBackground": case "dialogRadioBackgroundChecked":
                case "dialogRoundCheckBox": case "checkbox": case "checkboxSquareBackground":
                case "radioBackgroundChecked": case "windowBackgroundChecked":
                case "switchTrackChecked": case "switchTrackBlueChecked": case "switch2TrackChecked":
                case "chat_attachCheckBoxBackground": return accent;
                case "chats_unreadCounterText": case "dialogCheckboxSquareCheck": case "dialogRoundCheckBoxCheck":
                case "checkboxCheck": case "checkboxSquareCheck": case "windowBackgroundCheckText":
                case "switchTrackBlueThumbChecked": case "chat_attachCheckBoxCheck": return role("onPrimary");
                case "chats_unreadCounterMuted": case "chats_tabUnreadUnactiveBackground":
                case "switchTrack": case "switchTrackBlue": case "switch2Track": return outline;
                case "switchTrackBlueThumb": return role("outline");
                case "chats_pinnedOverlay": return alpha(accent, 7);
                case "chats_tabletSelectedOverlay": case "chat_selectedBackground": return alpha(accent, 25);
                case "chats_archiveBackground": case "chats_archivePinBackground": return selected;
                case "chats_archiveIcon": case "chats_archiveText": return onSelected;
                case "chats_menuTopShadow": case "chats_menuTopShadowCats":
                case "windowBackgroundGrayShadow": case "dialogCardShadow": return 0;
                case "divider": case "dialogGrayLine": case "actionBarDefaultSubmenuSeparator":
                case "dialogShadowLine": return alpha(outline, dark ? 96 : 128);
                case "listSelector": case "settings_listSelector": case "dialogButtonSelector":
                case "actionBarDefaultSelector": case "actionBarDefaultArchivedSelector":
                case "actionBarActionModeDefaultSelector": case "actionBarTabSelector": return alpha(accent, 24);
                case "chat_outBubble": return bubble;
                case "chat_outBubbleSelected": case "chat_inBubbleSelected": return selected;
                case "chat_outBubbleGradient1": case "chat_outBubbleGradient2": case "chat_outBubbleGradient3":
                case "chat_outBubbleGradientAnimated": return 0;
                case "chat_outBubbleSelectedOverlay": case "chat_outBubbleGradientSelectedOverlay":
                case "chat_inBubbleSelectedOverlay": return alpha(accent, 25);
                case "chat_inBubbleShadow": case "chat_outBubbleShadow": return 0;
                case "chat_messageTextIn": return text;
                case "chat_messageTextOut": return onBubble;
                case "chat_serviceText": case "chat_serviceLink": case "chat_serviceIcon": return onSelected;
                case "chat_serviceBackground": return selected;
                case "chat_serviceBackgroundSelected": return bubble;
                case "chat_sentError": case "chats_sentError": case "text_RedRegular": case "text_RedBold":
                case "chats_draft": case "dialogSwipeRemove": return role("error");
                case "chat_sentErrorIcon": case "chats_sentErrorIcon": return role("onError");
                case "dialogInputField": case "windowBackgroundWhiteInputField": return outline;
                case "dialogInputFieldActivated": case "windowBackgroundWhiteInputFieldActivated":
                case "chat_messagePanelCursor": case "chat_TextSelectionCursor": case "chat_outTextSelectionCursor": return accent;
                case "windowBackgroundWhiteLinkSelection": case "dialogLinkSelection": case "chat_linkSelectBackground":
                case "chat_outLinkSelectBackground": case "chat_textSelectBackground": return alpha(accent, 42);
                case "profile_actionBackground": return bubble;
                case "profile_actionIcon": return onBubble;
                case "profile_actionPressedBackground": return selected;
                case "profile_title": return text;
                case "profile_status": return muted;
                case "avatar_backgroundInProfileBlue": case "avatar_backgroundActionBarBlue": return surface;
                case "avatar_actionBarIconBlue": return muted;
                case "avatar_subtitleInProfileBlue": return muted;
                case "avatar_actionBarSelectorBlue": return alpha(accent, 24);
                case "glass_defaultIcon": case "glass_defaultText": case "glass_tabSelectedText": return text;
                case "glass_tabUnselected": return muted;
                case "glass_tabSelected": case "glass_targetMainTabs": case "glass_targetMainTopPanel": return low;
                default: break;
            }
            if (name.startsWith("windowBackgroundWhiteGrayText") || name.equals("windowBackgroundWhiteGrayIcon")
                    || name.equals("windowBackgroundWhiteHintText") || name.startsWith("dialogTextGray")) return muted;
            if (name.startsWith("windowBackgroundWhiteBlue") || name.startsWith("dialogTextBlue")
                    || name.equals("windowBackgroundWhiteLinkText") || name.equals("windowBackgroundWhiteValueText")
                    || name.equals("dialogTextLink") || name.equals("dialogButton") || name.equals("actionBarTabActiveText")
                    || name.equals("actionBarTabLine") || name.equals("progressCircle") || name.equals("chats_actionMessage")
                    || name.equals("chats_sentCheck") || name.equals("chats_sentReadCheck")
                    || name.equals("chats_menuItemCheck") || name.equals("dialogLineProgress")
                    || name.equals("telegram_color") || name.equals("telegram_color_text")) return accent;
            // Message metadata remains legible on the appropriate incoming/outgoing tonal bubble.
            if (name.startsWith("chat_out") || name.startsWith("chat_in")) {
                boolean outgoing = name.startsWith("chat_out");
                if (name.contains("TimeText") || name.contains("TimeSelectedText") || name.contains("FileInfo")
                        || name.contains("AudioDuration") || name.contains("ContactPhone") || name.contains("VenueInfo")
                        || name.endsWith("Views") || name.endsWith("ViewsSelected") || name.endsWith("Menu")
                        || name.endsWith("MenuSelected") || name.contains("AudioPerformer") || name.contains("AdminText"))
                    return outgoing ? onBubble : muted;
                if (name.contains("NameText") || name.contains("TitleText") || name.contains("ReplyMessageText"))
                    return outgoing ? onBubble : text;
                if (name.contains("ReplyLine") || name.contains("PreviewLine") || name.contains("SeekbarFill")
                        || name.contains("VoiceSeekbarFill") || name.contains("SentCheck") || name.contains("SentClock")
                        || name.endsWith("Loader") || name.endsWith("LoaderSelected") || name.contains("AudioProgress")
                        || name.contains("PreviewInstantText")) return outgoing ? onBubble : accent;
                if (name.contains("AudioSeekbar") || name.contains("VoiceSeekbar") || name.contains("FileBackground"))
                    return alpha(outgoing ? onBubble : accent, 45);
                if (name.contains("ReactionButtonBackground")) return selected;
            }
            if (name.equals("chat_messageLinkIn") || name.equals("chat_messageLinkOut")
                    || name.equals("chat_messagePanelSend") || name.equals("chat_emojiPanelIconSelected")
                    || name.equals("chat_emojiPanelBackspace") || name.equals("chat_emojiPanelNewTrending")) return accent;
            return null; // Media overlays, semantic call colors, avatars and third-party themes retain their semantics.
        }
    }
}
