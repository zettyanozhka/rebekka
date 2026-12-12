package org.telegram.messenger.rebekka;

/** Pure, testable limits for device-local media. No Telegram uploads or original-file edits. */
public final class RebekkaLocalMediaPolicy {
    // A safety/storage bound, not a compression target. Never starve a six-second
    // animation merely to squeeze it under the old one-megabyte quota.
    public static final long MAX_OUTPUT_BYTES = 32L * 1024 * 1024;
    public static final long MAX_SOURCE_BYTES = 128L * 1024 * 1024;
    public static final long MAX_GIF_BYTES = 12L * 1024 * 1024;
    public static final int MAX_LOOP_MS = 6000;
    public static final int FPS = 30;
    public static final int MAX_PHOTO_EDGE = 2560;
    public static final int MAX_VIDEO_EDGE = 1920;
    public static final int MAX_DECODE_EDGE = 4096;
    public static final long MAX_DECODE_PIXELS = 12_000_000;
    private RebekkaLocalMediaPolicy() { }
    public static int loopDuration(long sourceMs) {
        if (sourceMs <= 0) throw new IllegalArgumentException("Не удалось определить длительность");
        return (int) Math.min(MAX_LOOP_MS, sourceMs);
    }
    public static int frameCount(int durationMs) {
        if (durationMs <= 0 || durationMs > MAX_LOOP_MS) throw new IllegalArgumentException("duration");
        return Math.max(1, (durationMs * FPS + 999) / 1000);
    }
    public static boolean validOutput(long bytes) { return bytes > 0 && bytes <= MAX_OUTPUT_BYTES; }
    public static int sampleSize(int width, int height) {
        if (width <= 0 || height <= 0 || width > 32768 || height > 32768) throw new IllegalArgumentException("Некорректный размер изображения");
        int sample = 1;
        while ((width + sample - 1) / sample > MAX_DECODE_EDGE
                || (height + sample - 1) / sample > MAX_DECODE_EDGE
                || (long) ((width + sample - 1) / sample) * ((height + sample - 1) / sample) > MAX_DECODE_PIXELS) sample *= 2;
        return sample;
    }

    /** Preserve useful source pixels; cover-crop and zoom must not invent detail. */
    public static int[] outputSize(int sourceWidth, int sourceHeight, boolean banner, float zoom, boolean video) {
        if (sourceWidth <= 0 || sourceHeight <= 0 || Float.isNaN(zoom) || Float.isInfinite(zoom) || zoom < 1 || zoom > 4)
            throw new IllegalArgumentException("Некорректный размер медиа");
        int edge = video ? MAX_VIDEO_EDGE : MAX_PHOTO_EDGE;
        int baseWidth = banner ? edge : edge * 9 / 16;
        int baseHeight = banner ? edge * 9 / 16 : edge;
        float factor = Math.min(1f, Math.min(sourceWidth / (baseWidth * zoom), sourceHeight / (baseHeight * zoom)));
        // Multiples of 16 preserve the exact 16:9 crop and suit AVC encoders.
        int units = (int) Math.floor(edge * factor / 16f);
        // Tiny saved GIFs still need the AVC/YUV420 minimum viewport; this is
        // the only deliberate upscale, never a request to invent HD detail.
        if (video && sourceWidth >= 16 && sourceHeight >= 16) units = Math.max(2, units & ~1);
        if (units < 1) throw new IllegalArgumentException("Изображение слишком маленькое для кадрирования");
        return banner ? new int[]{units * 16, units * 9} : new int[]{units * 9, units * 16};
    }

    public static int videoBitrate(int width, int height) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("video size");
        long pixels = (long) width * height;
        return pixels >= 2_500_000 ? 10_000_000 : (int) Math.max(1_500_000L, pixels * 4);
    }

    /** Largest exact 16:9/9:16 viewport accepted by a codec's advertised alignment. */
    public static int[] alignedVideoSize(int width, int height, int widthAlignment, int heightAlignment, int maxEdge) {
        if (width <= 0 || height <= 0 || widthAlignment <= 0 || heightAlignment <= 0 || maxEdge < 32)
            throw new IllegalArgumentException("codec size");
        boolean landscape = width >= height;
        int baseWidth = landscape ? 16 : 9, baseHeight = landscape ? 9 : 16;
        int step = lcm(2, lcm(widthAlignment / gcd(widthAlignment, baseWidth), heightAlignment / gcd(heightAlignment, baseHeight)));
        int units = Math.min(Math.min(width / baseWidth, height / baseHeight), maxEdge / 16);
        units -= units % step;
        return units < 2 ? null : new int[]{units * baseWidth, units * baseHeight};
    }

    private static int gcd(int a, int b) { while (b != 0) { int next = a % b; a = b; b = next; } return a; }
    private static int lcm(int a, int b) {
        long value = (long) (a / gcd(a, b)) * b;
        if (value > 32768) throw new IllegalArgumentException("codec alignment");
        return (int) value;
    }
}
