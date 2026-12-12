package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ReplacementSpan;

/** Presentation of locally retained messages. Never changes a Telegram TL message or its date. */
public final class RebekkaDeletedStyle {
    public static final int MARKER_COUNT = 4;
    public static final int[] COLORS = {
            0, 0xffff0000, 0xffdc2626, 0xffdb2777,
            0xffc026d3, 0xff9333ea, 0xff4f46e5, 0xff2563eb
    };

    private RebekkaDeletedStyle() { }

    public static String deletedLabel() {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language)
                ? "Удалено · сохранённая на устройстве копия" : "Deleted · copy saved on this device";
    }

    private static SharedPreferences prefs() {
        Context context = ApplicationLoader.applicationContext;
        return context == null ? null : context.getSharedPreferences("rebekka_deleted_style", Context.MODE_PRIVATE);
    }

    public static int marker() {
        SharedPreferences p = prefs();
        try { return p == null ? 1 : Math.max(0, Math.min(MARKER_COUNT - 1, p.getInt("marker", 1))); }
        catch (ClassCastException ignored) { return 1; }
    }

    public static void setMarker(int value) {
        SharedPreferences p = prefs();
        if (p != null) p.edit().putInt("marker", Math.max(0, Math.min(MARKER_COUNT - 1, value))).apply();
    }

    public static int color() {
        SharedPreferences p = prefs();
        int value;
        try { value = p == null ? COLORS[0] : p.getInt("color", COLORS[0]); }
        catch (ClassCastException ignored) { return COLORS[0]; }
        for (int allowed : COLORS) if (value == allowed) return value;
        return COLORS[0];
    }

    public static void setColor(int value) {
        for (int allowed : COLORS) if (value == allowed) {
            SharedPreferences p = prefs();
            if (p != null) p.edit().putInt("color", value).apply();
            return;
        }
    }

    public static int resolvedColor(int themedTimeColor) {
        int value = color();
        return value == 0 ? themedTimeColor : value;
    }

    public static boolean dim() {
        SharedPreferences p = prefs();
        try { return p == null || p.getBoolean("dim", true); }
        catch (ClassCastException ignored) { return true; }
    }

    public static void setDim(boolean value) {
        SharedPreferences p = prefs();
        if (p != null) p.edit().putBoolean("dim", value).apply();
    }

    public static boolean plainReplies() {
        SharedPreferences p = prefs();
        try { return p != null && p.getBoolean("plainReplies", false); }
        catch (ClassCastException ignored) { return false; }
    }

    public static void setPlainReplies(boolean value) {
        SharedPreferences p = prefs();
        if (p != null) p.edit().putBoolean("plainReplies", value).apply();
    }

    public static float alpha(MessageObject message) {
        return dim() && RebekkaDeletedMessages.isRetained(message) ? .7f : 1f;
    }

    /** The replacement span reserves real width; it does not overwrite time or delivery indicators. */
    public static CharSequence decorateTime(CharSequence time) {
        if (marker() == 0) return time == null ? "" : time;
        SpannableStringBuilder result = new SpannableStringBuilder("\ufffc ");
        result.setSpan(new MarkerSpan(marker(), color()), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (time != null) result.append(time);
        return result;
    }

    public static final class MarkerSpan extends ReplacementSpan {
        private final int marker, color;
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        public MarkerSpan(int marker, int color) {
            this.marker = Math.max(0, Math.min(MARKER_COUNT - 1, marker));
            this.color = color;
        }

        @Override public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) {
                Paint.FontMetricsInt original = paint.getFontMetricsInt();
                fm.top = original.top; fm.ascent = original.ascent;
                fm.descent = original.descent; fm.bottom = original.bottom;
            }
            return (int) Math.ceil(paint.getTextSize() * 1.15f);
        }

        @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x,
                                   int top, int y, int bottom, Paint paint) {
            float side = paint.getTextSize();
            float center = y + (paint.ascent() + paint.descent()) / 2f;
            int resolved = color == 0 ? paint.getColor() : color;
            int alpha = color == 0 ? paint.getAlpha() : Math.round(Color.alpha(resolved) * paint.getAlpha() / 255f);
            iconPaint.setColor(Color.argb(alpha,
                    Color.red(resolved), Color.green(resolved), Color.blue(resolved)));
            drawMarker(canvas, x, center - side / 2f, side, marker, iconPaint, path, rect);
        }
    }

    /** Four code-native monochrome icons, also used by the chooser preview. */
    public static void drawMarker(Canvas canvas, float x, float y, float side, int marker, Paint paint,
                                  Path path, RectF rect) {
        int save = canvas.save();
        canvas.translate(x, y);
        canvas.scale(side / 24f, side / 24f);
        paint.setStrokeWidth(1.8f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        path.reset();
        switch (marker) {
            case 0: // explicitly no visual marker; accessibility still identifies a retained copy
                break;
            case 2: // cross
                canvas.drawLine(6, 6, 18, 18, paint);
                canvas.drawLine(18, 6, 6, 18, paint);
                break;
            case 3: // eye crossed out
                path.moveTo(2, 12); path.cubicTo(7, 3, 17, 3, 22, 12);
                path.cubicTo(17, 21, 7, 21, 2, 12); path.close();
                canvas.drawPath(path, paint);
                canvas.drawCircle(12, 12, 3, paint);
                canvas.drawLine(3, 3, 21, 21, paint);
                break;
            default: // bin, matching the reference's default marker
                canvas.drawLine(4, 6, 20, 6, paint);
                path.moveTo(9, 6); path.lineTo(9, 3.5f); path.lineTo(15, 3.5f); path.lineTo(15, 6);
                canvas.drawPath(path, paint);
                path.reset(); path.moveTo(6.5f, 6); path.lineTo(7.5f, 20);
                path.lineTo(16.5f, 20); path.lineTo(17.5f, 6); canvas.drawPath(path, paint);
                canvas.drawLine(10, 9, 10.5f, 17, paint); canvas.drawLine(14, 9, 13.5f, 17, paint);
                break;
        }
        canvas.restoreToCount(save);
    }
}
