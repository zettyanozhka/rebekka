package org.telegram.messenger.rebekka;

/** In-memory main-transport policy. Never changes the user's saved bypass preference. */
public final class RebekkaBypassVpnPolicy {
    private boolean networkKnown;
    private boolean vpnActive;
    private boolean routingEnabled;

    /**
     * A null observation means Android has not supplied the app's default-network
     * capabilities yet. Retain the last confirmed transport, rather than toggling
     * the route during handover. A cold unknown network cannot start the bridge.
     * Call from one owner or under the owner's lock.
     */
    public boolean update(boolean requestedEnabled, Boolean activeNetworkVpn) {
        if (activeNetworkVpn != null) {
            networkKnown = true;
            vpnActive = activeNetworkVpn;
        }
        boolean next = requestedEnabled && networkKnown && !vpnActive;
        boolean changed = routingEnabled != next;
        routingEnabled = next;
        return changed;
    }

    public boolean isRoutingEnabled() {
        return routingEnabled;
    }

    public boolean isVpnActive() {
        return networkKnown && vpnActive;
    }

    public boolean hasKnownNetwork() {
        return networkKnown;
    }
}
