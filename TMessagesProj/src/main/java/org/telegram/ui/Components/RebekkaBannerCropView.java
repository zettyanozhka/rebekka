package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Outline;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewOutlineProvider;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.rebekka.RebekkaBannerCrop;

/** Cover-crop editor for profile banners and private wallpapers. Transforms are baked into the derivative. */
public final class RebekkaBannerCropView extends View {
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final ScaleGestureDetector scaleDetector;
    private Bitmap bitmap;
    private RebekkaBannerCrop crop = RebekkaBannerCrop.CENTER;
    private float lastX, lastY;
    private Runnable changed;

    public RebekkaBannerCropView(Context context) {
        super(context);
        setContentDescription("Масштаб и положение фона");
        // This is a single still poster, not the animated playback surface.
        // Some vendor HWUI drivers retain only the first texture strip when a
        // large portrait crop is transformed under a rounded outline. Rasterize
        // this bounded editor layer consistently; playback stays accelerated.
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        // ShapeDrawable.ConstantState can retain an empty shape outline on HWUI
        // while a software View.draw() still paints the correct bitmap. Bind the
        // actual clip to this View's dimensions, independent of the background.
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), AndroidUtilities.dp(20));
                outline.setAlpha(1f);
            }
        });
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                setZoom(crop.zoom * detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
    }
    public void setImage(Bitmap image) { bitmap = image; crop = RebekkaBannerCrop.CENTER; invalidate(); }
    public void setOnCropChanged(Runnable listener) { changed = listener; }
    public RebekkaBannerCrop getCrop() { return crop; }
    public void setCrop(RebekkaBannerCrop value) { crop = value == null ? RebekkaBannerCrop.CENTER : value; notifyChanged(); }
    public void resetCrop() { crop = RebekkaBannerCrop.CENTER; notifyChanged(); }
    public void setZoom(float zoom) { setZoom(zoom, getWidth() / 2f, getHeight() / 2f); }
    private void setZoom(float zoom, float x, float y) {
        if (bitmap == null || getWidth() == 0 || getHeight() == 0) return;
        crop = crop.zoomAround(zoom, x, y, bitmap.getWidth(), bitmap.getHeight(), getWidth(), getHeight());
        notifyChanged();
    }
    private void notifyChanged() { invalidate(); if (changed != null) changed.run(); }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bitmap == null || bitmap.isRecycled() || getWidth() == 0 || getHeight() == 0) return;
        canvas.drawColor(Color.BLACK);
        float[] placed = crop.placement(bitmap.getWidth(), bitmap.getHeight(), getWidth(), getHeight());
        Matrix matrix = new Matrix();
        matrix.setScale(placed[0], placed[0]);
        matrix.postTranslate(placed[1], placed[2]);
        canvas.drawBitmap(bitmap, matrix, paint);
    }
    @Override public boolean onTouchEvent(MotionEvent event) {
        if (bitmap == null || !isEnabled() || getWidth() == 0 || getHeight() == 0) return false;
        scaleDetector.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = event.getX(); lastY = event.getY();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (event.getPointerCount() == 1 && !scaleDetector.isInProgress()) {
                    crop = crop.pan(event.getX() - lastX, event.getY() - lastY, bitmap.getWidth(), bitmap.getHeight(), getWidth(), getHeight());
                    notifyChanged();
                }
                lastX = event.getX(); lastY = event.getY();
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                int remaining = event.getActionIndex() == 0 ? 1 : 0;
                if (remaining < event.getPointerCount()) { lastX = event.getX(remaining); lastY = event.getY(remaining); }
                return true;
            case MotionEvent.ACTION_UP:
                performClick();
            case MotionEvent.ACTION_CANCEL:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default: return true;
        }
    }
    @Override public boolean performClick() { super.performClick(); return true; }
}
