package org.telegram.messenger.rebekka;

/** Defaults for the no-proven-FCM client; explicitly saved choices always win. */
public final class RebekkaNotificationPolicy {
    private RebekkaNotificationPolicy() { }

    public static boolean option(boolean localPresent, boolean localValue,
                                 boolean globalPresent, boolean globalValue) {
        return localPresent ? localValue : !globalPresent || globalValue;
    }

    public static boolean keepAlive(boolean activated, boolean enabled) {
        return activated && enabled;
    }
}
