package org.telegram.messenger;

/** Device-independent fallback for the opt-in profile camera/island animation. */
public final class RebekkaProfileAvatarCollapse {
    private RebekkaProfileAvatarCollapse() { }

    /**
     * Without the camera effect the avatar stays in its expanded position, so hide
     * it before the collapsing name reaches that position. No notch coordinates,
     * image decoding, or other animation preferences are involved.
     */
    public static float stationaryAlpha(float collapseProgress) {
        if (Float.isNaN(collapseProgress)) return 1f;
        return Math.max(0f, Math.min(1f, 1f - collapseProgress * 4f));
    }
}
