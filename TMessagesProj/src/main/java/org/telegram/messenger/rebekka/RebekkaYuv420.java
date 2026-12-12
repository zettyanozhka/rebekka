package org.telegram.messenger.rebekka;

import java.nio.ByteBuffer;

/** Bounded two-row RGB -> BT.601 limited-range YUV420 conversion. No frame-sized scratch allocation. */
public final class RebekkaYuv420 {
    private RebekkaYuv420() { }
    public static void convertRows(int[] pixels, int width, byte[] y, byte[] u, byte[] v) {
        if (width <= 0 || (width & 1) != 0 || pixels.length < width * 2 || y.length < width * 2
                || u.length < width / 2 || v.length < width / 2) throw new IllegalArgumentException("YUV rows");
        for (int x = 0; x < width * 2; x++) {
            int color = pixels[x], r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
            y[x] = (byte) (((66 * r + 129 * g + 25 * b + 128) >> 8) + 16);
        }
        for (int x = 0; x < width; x += 2) {
            int a = pixels[x], b = pixels[x + 1], c = pixels[width + x], d = pixels[width + x + 1];
            int r = (((a >> 16) & 255) + ((b >> 16) & 255) + ((c >> 16) & 255) + ((d >> 16) & 255) + 2) / 4;
            int g = (((a >> 8) & 255) + ((b >> 8) & 255) + ((c >> 8) & 255) + ((d >> 8) & 255) + 2) / 4;
            int blue = ((a & 255) + (b & 255) + (c & 255) + (d & 255) + 2) / 4;
            u[x / 2] = (byte) (((-38 * r - 74 * g + 112 * blue + 128) >> 8) + 128);
            v[x / 2] = (byte) (((112 * r - 94 * g - 18 * blue + 128) >> 8) + 128);
        }
    }
    /** Honors both the accessible plane origin and vendor row/pixel padding. */
    public static void putRow(ByteBuffer buffer, int start, int rowStride, int pixelStride, int row, byte[] bytes, int offset, int count) {
        long position = (long) start + (long) row * rowStride;
        if (row < 0 || start < 0 || count < 1 || offset < 0 || offset > bytes.length - count || pixelStride < 1 || rowStride < 1
                || position < 0 || position + (long) (count - 1) * pixelStride >= buffer.limit())
            throw new IllegalArgumentException("Некорректный буфер YUV кодировщика");
        if (pixelStride == 1) { buffer.position((int) position); buffer.put(bytes, offset, count); }
        else for (int x = 0; x < count; x++) buffer.put((int) position + x * pixelStride, bytes[offset + x]);
    }
}
