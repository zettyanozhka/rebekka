package org.telegram.messenger;

import java.util.HashMap;

public final class UserConfig {
    private static final HashMap<Integer, UserConfig> accounts = new HashMap<>();
    public long owner;
    public boolean activated;
    public static UserConfig getInstance(int account) { return accounts.computeIfAbsent(account, ignored -> new UserConfig()); }
    public long getClientUserId() { return owner; }
    public boolean isClientActivated() { return activated; }
}
