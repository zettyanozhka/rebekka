package org.telegram.messenger;

/** Platform-free geometry/settling rules used by the real classic drawer and host tests. */
public final class RebekkaClassicDrawerState {
    private RebekkaClassicDrawerState() { }
    public static float clamp(float value) { return Math.max(0f, Math.min(1f, value)); }
    public static int width(int screenWidth, int targetWidth, int exposedEdge) {
        return Math.max(1, Math.min(targetWidth, screenWidth - Math.max(0, exposedEdge)));
    }
    public static float dragged(float startProgress, float deltaX, int drawerWidth) {
        return clamp(startProgress + deltaX / Math.max(1, drawerWidth));
    }
    public static boolean settleOpen(float progress, float velocityX, float minimumFling) {
        return Math.abs(velocityX) >= Math.max(1, minimumFling) ? velocityX > 0 : progress >= .5f;
    }
}
