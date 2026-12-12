package org.telegram.messenger.rebekka;

/** Non-blocking cancellation/commit handshake for one local-media import.
 *
 * The caller may report cancellation only while publication of the new local
 * file has not started. The worker must claim the commit boundary before
 * changing preferences or deleting the previous file. The monitor protects
 * only the state transition, never file I/O or SharedPreferences.commit().
 */
public final class RebekkaMediaCommitGate {
    private static final int OPEN = 0, CANCELLED = 1, COMMIT_STARTED = 2;
    private int state = OPEN;

    public synchronized boolean tryCancel() {
        if (state != OPEN) return false;
        state = CANCELLED;
        return true;
    }

    public synchronized boolean tryBeginCommit() {
        if (state != OPEN) return false;
        state = COMMIT_STARTED;
        return true;
    }
}
