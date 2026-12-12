package org.telegram.messenger.rebekka;

/** Immutable cover crop shared by the gesture preview and photo/GIF/video encoders. */
public final class RebekkaBannerCrop {
    public static final RebekkaBannerCrop CENTER = new RebekkaBannerCrop(1, .5f, .5f);
    public final float zoom, positionX, positionY;

    public RebekkaBannerCrop(float zoom, float positionX, float positionY) {
        this.zoom = bounded(zoom, 1, 4);
        this.positionX = bounded(positionX, 0, 1);
        this.positionY = bounded(positionY, 0, 1);
    }

    private static float bounded(float value, float min, float max) {
        if (Float.isNaN(value) || Float.isInfinite(value)) throw new IllegalArgumentException("crop");
        return Math.max(min, Math.min(max, value));
    }

    /** scale, left and top in destination pixels; never exposes an empty edge. */
    public float[] placement(int sourceWidth, int sourceHeight, int width, int height) {
        if (sourceWidth <= 0 || sourceHeight <= 0 || width <= 0 || height <= 0) throw new IllegalArgumentException("crop size");
        float scale = Math.max(width / (float) sourceWidth, height / (float) sourceHeight) * zoom;
        return new float[]{scale, -Math.max(0, sourceWidth * scale - width) * positionX, -Math.max(0, sourceHeight * scale - height) * positionY};
    }

    public RebekkaBannerCrop pan(float dx, float dy, int sourceWidth, int sourceHeight, int width, int height) {
        float[] placed = placement(sourceWidth, sourceHeight, width, height);
        return fromPlacement(zoom, placed[1] + dx, placed[2] + dy, sourceWidth, sourceHeight, width, height);
    }

    public RebekkaBannerCrop zoomAround(float zoom, float focusX, float focusY, int sourceWidth, int sourceHeight, int width, int height) {
        float[] placed = placement(sourceWidth, sourceHeight, width, height);
        float nextZoom = bounded(zoom, 1, 4);
        float nextScale = placed[0] * nextZoom / this.zoom;
        return fromPlacement(nextZoom, focusX - (focusX - placed[1]) / placed[0] * nextScale,
                focusY - (focusY - placed[2]) / placed[0] * nextScale, sourceWidth, sourceHeight, width, height);
    }

    private static RebekkaBannerCrop fromPlacement(float zoom, float left, float top, int sourceWidth, int sourceHeight, int width, int height) {
        float scale = Math.max(width / (float) sourceWidth, height / (float) sourceHeight) * zoom;
        float overflowX = Math.max(0, sourceWidth * scale - width), overflowY = Math.max(0, sourceHeight * scale - height);
        return new RebekkaBannerCrop(zoom, overflowX > 0 ? -left / overflowX : .5f, overflowY > 0 ? -top / overflowY : .5f);
    }
}
