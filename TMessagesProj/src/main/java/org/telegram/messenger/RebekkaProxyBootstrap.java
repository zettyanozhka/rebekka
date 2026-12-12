/*
 * Rebekka is an unofficial Telegram client based on Telegram for Android.
 * This file is licensed under GNU GPL v. 2 or later, like the upstream app.
 */
package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Looper;
import android.util.Log;

import org.telegram.messenger.rebekka.RebekkaBypassVpnPolicy;
import org.telegram.tgnet.ConnectionsManager;

/** Owns Rebekka's bypass switch independently of Telegram's user proxy settings. */
public final class RebekkaProxyBootstrap {

    private static final String ENABLED_KEY = "rebekka_bypass_enabled";
    private static final String LEGACY_CONFIG_FINGERPRINT_KEY = "rebekka_proxy_config_fingerprint";
    private static boolean legacyProxyMigrated;
    private static final Object routingLock = new Object();
    private static final RebekkaBypassVpnPolicy vpnPolicy = new RebekkaBypassVpnPolicy();
    private static volatile boolean routingStateInitialized;
    private static volatile boolean routingEnabled;
    private static volatile boolean vpnActive;

    private RebekkaProxyBootstrap() {
    }

    public static boolean isEnabled() {
        return ApplicationLoader.applicationContext == null || preferences().getBoolean(ENABLED_KEY, true);
    }

    /** Effective MTProto routing; isEnabled() remains the user's saved choice. */
    public static boolean isRoutingEnabled() {
        ensureRoutingStateInitialized();
        return routingEnabled;
    }

    public static boolean isSuspendedForVpn() {
        ensureRoutingStateInitialized();
        return isEnabled() && vpnActive;
    }

    private static void ensureRoutingStateInitialized() {
        if (routingStateInitialized) return;
        synchronized (routingLock) {
            if (routingStateInitialized) return;
            updateRoutingStateLocked(readActiveNetworkVpn());
        }
    }

    /**
     * Observe only getActiveNetwork(): Android resolves it for this app's UID,
     * including VPN allow/disallow lists. A VPN used solely by another app must
     * not suspend Rebekka. Never scan getAllNetworks() or store network handles.
     */
    public static void refreshRoutingForActiveNetwork() {
        applyNetworkObservation(readActiveNetworkVpn());
    }

    /** Ordered registerDefaultNetworkCallback payload, already scoped to this app. */
    public static void onDefaultNetworkVpnObserved(boolean activeNetworkVpn) {
        applyNetworkObservation(activeNetworkVpn);
    }

    private static void applyNetworkObservation(Boolean activeNetworkVpn) {
        boolean changed;
        synchronized (routingLock) {
            changed = updateRoutingStateLocked(activeNetworkVpn);
        }
        if (changed) {
            AndroidUtilities.runOnUIThread(() -> {
                // Read the latest decision, not a captured old callback. Rapid
                // VPN/default-network handovers must not apply an obsolete route.
                RebekkaWsBridge.setEnabled(isRoutingEnabled());
                ConnectionsManager.reapplyRebekkaRouting();
            });
        }
    }

    private static boolean updateRoutingStateLocked(Boolean activeNetworkVpn) {
        boolean knownBefore = vpnPolicy.hasKnownNetwork();
        boolean requested = isEnabled();
        boolean changed = vpnPolicy.update(requested, activeNetworkVpn);
        routingEnabled = vpnPolicy.isRoutingEnabled();
        vpnActive = vpnPolicy.isVpnActive();
        routingStateInitialized = true;
        if (changed || !knownBefore && vpnPolicy.hasKnownNetwork()) {
            // This is a Java routing decision, not proof the queued native
            // connection has completed. No endpoints, account or network IDs.
            Log.i("RebekkaRouting", "route_decision bypass_requested=" + requested
                    + " bypass_effective=" + routingEnabled + " vpn=" + vpnActive);
        }
        return changed;
    }

    private static Boolean readActiveNetworkVpn() {
        Context context = ApplicationLoader.applicationContext;
        if (context == null) return null;
        try {
            ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network active = manager == null ? null : manager.getActiveNetwork();
            NetworkCapabilities capabilities = active == null ? null : manager.getNetworkCapabilities(active);
            // VALIDATED/INTERNET are not prerequisites for recognizing a VPN.
            // A brief missing-capabilities observation is not proof it stopped.
            return capabilities == null ? null : capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static void setEnabled(boolean enabled) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread(() -> setEnabled(enabled));
            return;
        }
        migrateLegacyProxy(false);
        if (isEnabled() == enabled) {
            return;
        }
        preferences().edit().putBoolean(ENABLED_KEY, enabled).apply();
        if (!enabled) org.telegram.messenger.voip.VoIPService.stopRebekkaMediaRelayIfActive();
        refreshRoutingForActiveNetwork();
    }

    public static void applyBundledProxyIfNeeded(boolean localWsBridgeReady) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread(() -> applyBundledProxyIfNeeded(localWsBridgeReady));
            return;
        }
        // Kept as the startup/listener hook for older callers. Routing is selected
        // directly by ConnectionsManager; this must never create a user proxy entry.
        migrateLegacyProxy(false);
    }

    /** The bundled listener is not a user-configured Telegram proxy. */
    public static boolean isInternalProxyEndpoint(String address, int port) {
        if (port != RebekkaWsBridge.PORT || address == null) {
            return false;
        }
        String host = address.trim();
        return RebekkaWsBridge.HOST.equals(host) || "localhost".equalsIgnoreCase(host)
                || "::1".equals(host) || "[::1]".equals(host);
    }

    /** Also run when opening proxy settings, including entries restored/imported after startup. */
    public static void removeInternalProxyEntries() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread(RebekkaProxyBootstrap::removeInternalProxyEntries);
            return;
        }
        migrateLegacyProxy(true);
    }

    private static SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
    }

    private static void migrateLegacyProxy(boolean force) {
        if (legacyProxyMigrated && !force) {
            return;
        }
        SharedPreferences preferences = preferences();
        SharedConfig.loadProxyList();
        // Old builds stored several secret formats. The reserved local endpoint,
        // not a particular secret/username format, identifies our own listener.
        // Other hosts and other local ports remain ordinary user proxy settings.
        boolean selectedLegacyProxy = isInternalProxyEndpoint(
                preferences.getString("proxy_ip", ""), preferences.getInt("proxy_port", 1080));
        boolean listChanged = false;
        for (int i = SharedConfig.proxyList.size() - 1; i >= 0; i--) {
            SharedConfig.ProxyInfo proxy = SharedConfig.proxyList.get(i);
            if (isInternalProxyEndpoint(proxy.address, proxy.port)) {
                if (SharedConfig.currentProxy == proxy) {
                    SharedConfig.currentProxy = null;
                }
                SharedConfig.proxyList.remove(i);
                listChanged = true;
            }
        }
        if (selectedLegacyProxy) {
            SharedConfig.currentProxy = null;
        }
        if (selectedLegacyProxy || preferences.contains(LEGACY_CONFIG_FINGERPRINT_KEY)) {
            SharedPreferences.Editor editor = preferences.edit().remove(LEGACY_CONFIG_FINGERPRINT_KEY);
            if (selectedLegacyProxy) {
                editor.remove("proxy_ip").remove("proxy_port").remove("proxy_user")
                        .remove("proxy_pass").remove("proxy_secret").remove("proxy_enabled")
                        .remove("proxy_enabled_calls");
            }
            editor.apply();
        }
        if (listChanged) {
            SharedConfig.saveProxyList();
        }
        legacyProxyMigrated = true;
    }

}
