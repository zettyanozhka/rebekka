package org.telegram.messenger.rebekka;

import java.util.ArrayList;
import java.util.TreeMap;

/** Event-only loopback uplink recovery. No Android, sockets, timers or persisted identifiers. */
public final class RebekkaBridgeRecoveryPolicy {
    public static final long ONLINE_DEBOUNCE_MS = 1_500L;
    public static final long NETWORK_RECOVERY_GAP_MS = 30_000L;
    public static final long CONNECTING_STALL_MS = 180_000L;
    public static final int MAX_STALL_RECOVERIES = 3;
    private static final long[] STALL_BACKOFF_MS = {180_000L, 300_000L, 600_000L};

    public static final class Decision {
        public final int[] accounts;
        public final boolean connectingOnly;
        public final String reason;

        private Decision(int[] accounts, boolean connectingOnly, String reason) {
            this.accounts = accounts;
            this.connectingOnly = connectingOnly;
            this.reason = reason;
        }
    }

    private static final Decision NONE = new Decision(new int[0], true, "none");
    private static final class Account {
        boolean activated;
        int state;
        long connectingSince = -1L;
        long lastRecoveryAt = -1L;
        int stallRecoveries;
    }

    private final TreeMap<Integer, Account> accounts = new TreeMap<>();
    private final int fixedAccountCount;
    private boolean enabled;
    private boolean networkKnown;
    private boolean online;
    private long networkHandle;
    private long stableOnlineSince = -1L;
    private boolean networkRecoveryPending;
    private long lastNetworkRecoveryAt = -1L;
    private int foregroundAccount = -1;
    private long foregroundSince = -1L;

    public RebekkaBridgeRecoveryPolicy(int accountCount) {
        if (accountCount < 1 || accountCount > 100) throw new IllegalArgumentException("accountCount");
        fixedAccountCount = accountCount;
        for (int i = 0; i < accountCount; i++) accounts.put(i, new Account());
    }

    /** Dynamic mode is lazy: arbitrary sparse indexes do not allocate empty slots. */
    public RebekkaBridgeRecoveryPolicy() { fixedAccountCount = -1; }

    public void setEnabled(boolean value) {
        if (enabled == value) return;
        enabled = value;
        networkRecoveryPending = false;
        foregroundAccount = -1;
        foregroundSince = -1L;
        for (Account account : accounts.values()) resetAccount(account);
    }

    /** The first callback establishes a baseline; it must not reconnect a cold start. */
    public void onNetworkAvailable(long handle, long now) {
        if (!networkKnown) {
            networkKnown = true;
            online = true;
            networkHandle = handle;
            stableOnlineSince = now;
            return;
        }
        if (online && networkHandle == handle) return;
        online = true;
        networkHandle = handle;
        stableOnlineSince = now;
        networkRecoveryPending = enabled;
    }

    /** A late onLost(oldWifi) must never erase a newer mobile/default network. */
    public void onNetworkLost(long handle) {
        if (!networkKnown || networkHandle != handle) return;
        online = false;
        stableOnlineSince = -1L;
        foregroundAccount = -1;
        foregroundSince = -1L;
    }

    public void onAccountState(int index, int state, boolean activated, long now) {
        if (index < 0 || (fixedAccountCount >= 0 && index >= fixedAccountCount)) return;
        Account account = accounts.get(index);
        if (account == null) {
            if (!enabled || !activated) return;
            accounts.put(index, account = new Account());
        }
        if (!enabled || !activated) {
            resetAccount(account);
            return;
        }
        account.activated = true;
        account.state = state;
        if (isConnecting(state)) {
            if (account.connectingSince < 0) account.connectingSince = now;
        } else {
            account.connectingSince = -1L;
            if (state == 3) {
                account.stallRecoveries = 0;
                account.lastRecoveryAt = -1L;
            }
        }
    }

    /** Call only from one queue, using elapsed time rather than the wall clock. */
    public Decision poll(long now, boolean listenerReady, boolean foreground, int selectedAccount) {
        if (!foreground || !enabled) {
            foregroundAccount = -1;
            foregroundSince = -1L;
            return NONE;
        }
        if (foregroundAccount != selectedAccount || foregroundSince < 0) {
            foregroundAccount = selectedAccount;
            foregroundSince = now;
        }
        if (!listenerReady || !networkKnown || !online || stableOnlineSince < 0
                || now - stableOnlineSince < ONLINE_DEBOUNCE_MS) return NONE;
        if (networkRecoveryPending && (lastNetworkRecoveryAt < 0
                || now - lastNetworkRecoveryAt >= NETWORK_RECOVERY_GAP_MS)) {
            ArrayList<Integer> active = new ArrayList<>();
            for (java.util.Map.Entry<Integer, Account> entry : accounts.entrySet()) {
                if (entry.getValue().activated) active.add(entry.getKey());
            }
            networkRecoveryPending = false;
            if (!active.isEmpty()) {
                int[] result = new int[active.size()];
                for (int i = 0; i < result.length; i++) {
                    result[i] = active.get(i);
                    accounts.get(result[i]).lastRecoveryAt = now;
                }
                lastNetworkRecoveryAt = now;
                return new Decision(result, false, "default_network_changed");
            }
        }
        Account account = accounts.get(selectedAccount);
        if (account == null) return NONE;
        if (!account.activated || !isConnecting(account.state) || account.connectingSince < 0
                || account.stallRecoveries >= MAX_STALL_RECOVERIES
                || now - Math.max(account.connectingSince, foregroundSince) < CONNECTING_STALL_MS) return NONE;
        long delay = STALL_BACKOFF_MS[Math.min(account.stallRecoveries, STALL_BACKOFF_MS.length - 1)];
        if (account.lastRecoveryAt >= 0 && now - account.lastRecoveryAt < delay) return NONE;
        account.lastRecoveryAt = now;
        account.stallRecoveries++;
        return new Decision(new int[]{selectedAccount}, true, "main_connection_stalled");
    }

    private static boolean isConnecting(int state) {
        return state == 1 || state == 4;
    }

    private static void resetAccount(Account account) {
        account.activated = false;
        account.state = 0;
        account.connectingSince = -1L;
        account.lastRecoveryAt = -1L;
        account.stallRecoveries = 0;
    }
}
