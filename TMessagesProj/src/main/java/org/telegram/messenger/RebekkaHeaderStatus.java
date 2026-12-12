package org.telegram.messenger;

/** Platform-free selection policy; changes no account or network status. */
public final class RebekkaHeaderStatus {
    private RebekkaHeaderStatus() { }
    public static boolean showGhost(boolean requested, boolean ghostActive, boolean hideTitleStatus) {
        return requested && ghostActive && !hideTitleStatus;
    }
}
