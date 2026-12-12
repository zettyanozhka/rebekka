package org.telegram.messenger.rebekka;

/** Pure wire limits. Neither a local Telegram ID nor a read capability proves ownership. */
public final class RebekkaSharedProfilePolicy {
    private RebekkaSharedProfilePolicy() { }
    public static final int MAX_MEDIA_BYTES = 32 * 1024 * 1024;
    public static boolean validId(long id) { return id > 0; }
    public static boolean validColor(long value) { return value >= -1 && value <= 4095; }
    public static boolean validStatus(long documentId, long until) {
        return documentId >= 0 && until >= 0 && until <= Integer.MAX_VALUE;
    }
    public static boolean validMedia(long owner, String mediaId, String path, String mime, long size, String sha256) {
        return owner > 0 && mediaId != null
                && mediaId.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
                && ("/api/app/shared-profiles/" + owner + "/" + mediaId + "/banner").equals(path)
                && ("image/jpeg".equals(mime) || "image/png".equals(mime) || "video/mp4".equals(mime))
                && size > 0 && size <= MAX_MEDIA_BYTES && sha256 != null && sha256.matches("[a-f0-9]{64}");
    }
    public static boolean mayWrite(long capturedOwner, long currentOwner, String automaticToken) {
        // A local account guard, NOT a server identity-verification assertion.
        return capturedOwner > 0 && capturedOwner == currentOwner && automaticToken != null
                && automaticToken.matches("[A-Za-z0-9_-]{32,128}");
    }
}
