/*
 * GPL-2.0-or-later. Monochrome ghost_status vector from the user-supplied AyuGram
 * 12.1.1 reference APK (resource 0x7f080292, res/hcN.xml). No launcher/brand asset.
 */
package org.telegram.ui.Components;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

import androidx.core.graphics.PathParser;

import org.telegram.messenger.AndroidUtilities;

/** Exact 26x26 even-odd path, tinted by the native status-drawable wrapper. */
public final class RebekkaGhostStatusDrawable extends Drawable {
    private static final String PATH = "M22.533,12.497V21.216C22.533,22.481 21.242,23.313 20.15,22.741C19.266,22.282 18.209,22.351 17.385,22.915C16.467,23.556 15.253,23.556 14.335,22.915L13.988,22.689C13.39,22.273 12.601,22.273 12.003,22.689L11.665,22.923C10.747,23.556 9.533,23.556 8.615,22.923C7.791,22.351 6.734,22.282 5.841,22.741C4.767,23.313 3.467,22.481 3.467,21.216V12.497C3.467,7.037 7.731,2.6 13,2.6C18.269,2.6 22.533,7.029 22.533,12.497ZM9.967,13C10.686,13 11.267,12.22 11.267,11.267C11.267,10.313 10.686,9.533 9.967,9.533C9.247,9.533 8.667,10.313 8.667,11.267C8.667,12.22 9.247,13 9.967,13ZM16.033,13C16.753,13 17.333,12.22 17.333,11.267C17.333,10.313 16.753,9.533 16.033,9.533C15.314,9.533 14.733,10.313 14.733,11.267C14.733,12.22 15.314,13 16.033,13Z";
    private final Path path = PathParser.createPathFromPathData(PATH);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public RebekkaGhostStatusDrawable() {
        path.setFillType(Path.FillType.EVEN_ODD);
        paint.setColor(0xffffffff);
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        int save = canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / 26f, bounds.height() / 26f);
        canvas.drawPath(path, paint);
        canvas.restoreToCount(save);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public int getIntrinsicWidth() { return AndroidUtilities.dp(26); }
    @Override public int getIntrinsicHeight() { return AndroidUtilities.dp(26); }
}
