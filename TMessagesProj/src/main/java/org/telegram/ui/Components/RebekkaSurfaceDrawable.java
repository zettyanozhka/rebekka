package org.telegram.ui.Components;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;

/** Flat M3 surface preserving the padding contract of Telegram's nine-patch backgrounds. */
public final class RebekkaSurfaceDrawable extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect contentPadding;
    private final boolean topCornersOnly;
    private final RectF surfaceBounds = new RectF();
    private final Path path = new Path();
    private final float[] corners = new float[8];

    public RebekkaSurfaceDrawable(Rect padding, boolean topCornersOnly) {
        this.contentPadding = new Rect(padding);
        this.topCornersOnly = topCornersOnly;
        paint.setColor(Color.WHITE);
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        surfaceBounds.set(bounds.left + contentPadding.left, bounds.top + contentPadding.top,
                bounds.right - contentPadding.right, bounds.bottom - contentPadding.bottom);
        final float radius = AndroidUtilities.dp(28);
        for (int i = 0; i < corners.length; i++) {
            corners[i] = topCornersOnly && i >= 4 ? 0 : radius;
        }
        path.reset();
        path.addRoundRect(surfaceBounds, corners, Path.Direction.CW);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        canvas.drawPath(path, paint);
    }

    @Override
    public boolean getPadding(@NonNull Rect padding) {
        padding.set(contentPadding);
        return true;
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public int getAlpha() {
        return paint.getAlpha();
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
