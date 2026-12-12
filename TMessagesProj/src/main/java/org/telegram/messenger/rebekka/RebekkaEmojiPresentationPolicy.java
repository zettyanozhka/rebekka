package org.telegram.messenger.rebekka;

/** Rendering/download policy only. Never grants Telegram Premium or authorizes an outgoing RPC. */
public final class RebekkaEmojiPresentationPolicy {
    private RebekkaEmojiPresentationPolicy() { }

    public static final long DOCUMENT_REBIND_COOLDOWN_MS = 30_000L;

    /** Custom-emoji entities use UTF-16 offsets. Validate before removing their Unicode fallback. */
    public static boolean validEntity(int offset, int length, int textLength, long documentId) {
        return documentId != 0 && offset >= 0 && length > 0 && textLength >= 0
                && offset <= textLength && length <= textLength - offset;
    }

    /** Initial request plus at most two delayed retries; permanent/FLOOD_WAIT failures are terminal. */
    public static long documentRetryDelayMs(int completedRetries, int errorCode) {
        if (completedRetries < 0 || completedRetries >= 2
                || errorCode == 400 || errorCode == 401 || errorCode == 403
                || errorCode == 404 || errorCode == 420 || errorCode == 429) {
            return -1;
        }
        return completedRetries == 0 ? 800L : 2_500L;
    }
}
