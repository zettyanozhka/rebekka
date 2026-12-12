package org.telegram.messenger.rebekka;

/** Pure render policy. This is not a Telegram entitlement or RPC authorization. */
public final class RebekkaLocalPremiumPolicy {
    private RebekkaLocalPremiumPolicy() { }

    public static boolean isOwner(boolean enabled, long activeOwner, long renderedUser) {
        return enabled && activeOwner > 0 && activeOwner == renderedUser;
    }

    public static boolean validColor(int color, boolean profile) {
        return color >= (profile ? -1 : 0) && color <= 4095;
    }

    public static boolean validEmoji(long documentId) { return documentId >= 0; }

    public static boolean statusExpired(int until, long nowSeconds) {
        return until > 0 && nowSeconds >= until;
    }
}
