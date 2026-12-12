/*
 * Rebekka is an unofficial Telegram client based on Telegram for Android.
 * This file is licensed under GNU GPL v. 2 or later, like the upstream app.
 */
package org.telegram.messenger;

import android.app.Application;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.SystemClock;
import android.util.Base64;

import org.telegram.messenger.rebekka.RebekkaBridgeRecoveryPolicy;
import org.telegram.tgnet.ConnectionsManager;

import java.io.FileInputStream;
import java.net.InetSocketAddress;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.github.valnesfjord.tgwsproxyrs.NativeProxy;

/** Runs the Android-native TG WS Proxy bridge as a loopback-only MTProxy. */
public final class RebekkaWsBridge {

    public static final String HOST = "127.0.0.1";
    public static final int PORT = 18443;
    public static final String RAW_SECRET = "80d818f825af3ec146729a73c4c9898b";
    public static final String PROXY_SECRET = "dd" + RAW_SECRET;

    private static final String CF_DOMAINS =
            "pclead.co.uk,offshor.co.uk,cakeisalie.co.uk,noskomnadzor.co.uk,lovetrue.co.uk,"
                    + "sorokdva.co.uk,pyatdesyatdva.co.uk,kartoshka.co.uk,sorokodin.co.uk,"
                    + "pyatdesyatodin.co.uk,notelega.co.uk,ebally.co.uk,nebally.co.uk,"
                    + "havegreatday.co.uk,pomogite.co.uk,fixtelega.co.uk,sadnews.co.uk,"
                    + "onedaychamp.co.uk,stopblocking.co.uk,nothingthere.co.uk";
    private static final String NATIVE_ARGUMENTS =
            "--host " + HOST + " --port " + PORT + " --secret " + RAW_SECRET
                    // Do not reuse idle prewarmed WSS connections: controlled fresh-key
                    // tests reproduced first-encrypted-RPC EOFs with the warm pool.
                    + " --pool-size 0 --max-connections 64 --cf-domain " + CF_DOMAINS
                    // All domains remain fallbacks for actual outgoing connections.
                    + " --cf-priority --cf-connect-timeout 3"
                    + " --ws-connect-timeout 5 --tcp-fallback-timeout 5 --no-outbound-proxy --quiet";
    private static final long STARTUP_RETRY_DELAY_MS = 1_000L;
    private static final long WATCHDOG_DELAY_MS = 15_000L;
    private static final int MAX_READINESS_FAILURES = 5;
    private static final long READINESS_FAILURE_WINDOW_MS = 30_000L;
    private static final int LISTENER_PROBE_TIMEOUT_MS = 500;
    private static final int MAX_DIAGNOSTIC_LINES = 32;
    private static final int MAX_DIAGNOSTIC_LINE_LENGTH = 1_024;
    private static final long DIAGNOSTIC_LOG_INTERVAL_MS = 30_000L;
    private static final long NETWORK_OBSERVER_RETRY_MS = 30_000L;
    private static final long TRANSPORT_PROBE_INTERVAL_MS = 120_000L;
    private static final int TRANSPORT_PROBE_TIMEOUT_MS = 2_000;
    private static final String[] TRANSPORT_PROBE_DOMAINS = {
            "pclead.co.uk", "offshor.co.uk", "cakeisalie.co.uk", "noskomnadzor.co.uk"
    };
    private static final ArrayDeque<String> diagnostics = new ArrayDeque<>();

    private static volatile DispatchQueue bridgeQueue;
    private static volatile boolean bypassEnabled;
    private static boolean mainProcess;
    private static boolean nativeLoaded;
    private static boolean nativeUnavailable;
    private static int readinessFailures;
    // -1, not 0: elapsedRealtime() can legitimately be zero on the first probe.
    private static long readinessFailureStartedAt = -1L;
    private static long lastReadinessFailureDiagnosticAt = -1L;
    private static long lastDiagnosticLogTime;
    // Owned exclusively by bridgeQueue; never retain network handles in diagnostics/storage.
    private static final RebekkaBridgeRecoveryPolicy recoveryPolicy =
            new RebekkaBridgeRecoveryPolicy();
    private static ConnectivityManager connectivityManager;
    private static ConnectivityManager.NetworkCallback defaultNetworkCallback;
    private static long callbackDefaultNetworkHandle;
    private static long lastObservedNetworkHandle;
    // These fields are owned by bridgeQueue. Never store a credential or URL in diagnostics.
    private static boolean plaintextFallback;
    private static boolean nativePlaintextMode;
    private static boolean transportProbeInFlight;
    private static long lastTransportProbeAt;
    private static long transportProbeNetworkHandle;
    private static final Runnable retryNetworkObserver = new Runnable() {
        @Override
        public void run() {
            if (!mainProcess || defaultNetworkCallback != null) return;
            RebekkaProxyBootstrap.refreshRoutingForActiveNetwork();
            registerNetworkObserver();
        }
    };
    private static final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (!bypassEnabled || !RebekkaProxyBootstrap.isRoutingEnabled() || !mainProcess) {
                return;
            }
            scheduleTransportProbe();
            boolean ready = false;
            try {
                if (!nativeLoaded) {
                    NativeProxy.load();
                    nativeLoaded = true;
                }
                if (!bypassEnabled) {
                    stopNativeBridge();
                    return;
                }
                boolean running = NativeProxy.nativeIsRunning();
                if (running && nativePlaintextMode != plaintextFallback) {
                    recordDiagnostic(plaintextFallback
                            ? "transport_switch secure_to_cleartext_fallback"
                            : "transport_switch cleartext_fallback_to_secure");
                    NativeProxy.nativeStop();
                    running = NativeProxy.nativeIsRunning();
                }
                if (!running) {
                    resetReadinessFailures();
                    String arguments = NATIVE_ARGUMENTS
                            + (plaintextFallback ? " --cf-disable-tls" : "");
                    String error = NativeProxy.nativeStart(arguments);
                    if (error != null) {
                        recordDiagnostic("could not start native bridge: " + error);
                    } else {
                        nativePlaintextMode = plaintextFallback;
                        running = NativeProxy.nativeIsRunning();
                    }
                }
                ready = running && canConnect();
                if (!bypassEnabled) {
                    resetReadinessFailures();
                    return;
                }
                if (ready && bypassEnabled) {
                    resetReadinessFailures();
                    RebekkaProxyBootstrap.applyBundledProxyIfNeeded(true);
                    recoverStaleMainConnections();
                } else if (running) {
                    long now = SystemClock.elapsedRealtime();
                    if (readinessFailureStartedAt < 0) {
                        readinessFailureStartedAt = now;
                    }
                    readinessFailures++;
                    long failedFor = now - readinessFailureStartedAt;
                    if (lastReadinessFailureDiagnosticAt < 0
                            || now - lastReadinessFailureDiagnosticAt >= DIAGNOSTIC_LOG_INTERVAL_MS) {
                        recordDiagnostic("listener_probe_failed count=" + readinessFailures
                                + " elapsed_ms=" + failedFor);
                        lastReadinessFailureDiagnosticAt = now;
                    }
                    // A brief scheduling stall must not tear down every active account.
                    // Require both repeated failures and a sustained local-listener outage.
                    if (readinessFailures >= MAX_READINESS_FAILURES
                            && failedFor >= READINESS_FAILURE_WINDOW_MS) {
                        recordDiagnostic("worker_restart reason=listener_unavailable count="
                                + readinessFailures + " elapsed_ms=" + failedFor);
                        NativeProxy.nativeStop();
                        resetReadinessFailures();
                    }
                }
            } catch (LinkageError error) {
                nativeUnavailable = true;
                recordDiagnostic("native bridge is unavailable: " + error.getClass().getSimpleName()
                        + ": " + error.getMessage());
            } catch (Throwable error) {
                recordDiagnostic("native bridge health check failed: " + error.getClass().getSimpleName()
                        + ": " + error.getMessage());
            } finally {
                if (bypassEnabled && mainProcess && !nativeUnavailable) {
                    bridgeQueue.postRunnable(this, ready ? WATCHDOG_DELAY_MS : STARTUP_RETRY_DELAY_MS);
                }
            }
        }
    };

    private RebekkaWsBridge() {
    }

    public static synchronized void start() {
        if (bridgeQueue != null) {
            return;
        }
        // The first route decision must observe an already-running system VPN,
        // before either the native listener or an account's proxy is selected.
        bypassEnabled = RebekkaProxyBootstrap.isRoutingEnabled();
        bridgeQueue = new DispatchQueue("RebekkaWsBridge");
        bridgeQueue.postRunnable(() -> {
            mainProcess = isMainProcess();
            if (mainProcess) {
                RebekkaProxyBootstrap.refreshRoutingForActiveNetwork();
                bypassEnabled = RebekkaProxyBootstrap.isRoutingEnabled();
            }
            recoveryPolicy.setEnabled(bypassEnabled);
            if (mainProcess) registerNetworkObserver();
            if (mainProcess && bypassEnabled) {
                watchdog.run();
            }
        });
    }

    public static void setEnabled(boolean enabled) {
        start();
        // Publish the effective route before the queued stop. A native callback arriving
        // in that window must not schedule a replacement worker.
        if (bypassEnabled == enabled) return;
        bypassEnabled = enabled;
        DispatchQueue queue = bridgeQueue;
        queue.postRunnable(() -> {
            queue.cancelRunnable(watchdog);
            resetReadinessFailures();
            recoveryPolicy.setEnabled(bypassEnabled);
            if (!mainProcess) {
                return;
            }
            if (bypassEnabled) {
                if (!nativeUnavailable) {
                    watchdog.run();
                }
            } else {
                plaintextFallback = false;
                lastTransportProbeAt = 0;
                stopNativeBridge();
            }
        });
    }

    private static void registerNetworkObserver() {
        try {
            connectivityManager = (ConnectivityManager) ApplicationLoader.applicationContext
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (defaultNetworkCallback != null) return;
            if (connectivityManager == null) throw new IllegalStateException("Connectivity service unavailable");
            defaultNetworkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    DispatchQueue queue = bridgeQueue;
                    if (queue == null) return;
                    final long handle = network.getNetworkHandle();
                    queue.postRunnable(() -> {
                        callbackDefaultNetworkHandle = handle;
                        plaintextFallback = false;
                        lastTransportProbeAt = 0;
                        recoveryPolicy.onNetworkAvailable(handle, SystemClock.elapsedRealtime());
                        requestHealthCheck(RebekkaBridgeRecoveryPolicy.ONLINE_DEBOUNCE_MS);
                    });
                }

                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
                    DispatchQueue queue = bridgeQueue;
                    if (queue == null) return;
                    final long handle = network.getNetworkHandle();
                    final boolean vpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
                    queue.postRunnable(() -> {
                        // Android supplies ordered capabilities after onAvailable.
                        // Do not synchronously re-query them from this callback:
                        // that can return stale/null data during a VPN handover.
                        if (callbackDefaultNetworkHandle == handle) {
                            RebekkaProxyBootstrap.onDefaultNetworkVpnObserved(vpn);
                        }
                    });
                }

                @Override
                public void onLost(Network network) {
                    DispatchQueue queue = bridgeQueue;
                    if (queue == null) return;
                    final long handle = network.getNetworkHandle();
                    queue.postRunnable(() -> {
                        recoveryPolicy.onNetworkLost(handle);
                        if (callbackDefaultNetworkHandle == handle) callbackDefaultNetworkHandle = 0;
                        // Missing capabilities do not prove VPN is off. The next
                        // default's ordered capabilities restore the saved choice.
                    });
                }
            };
            connectivityManager.registerDefaultNetworkCallback(defaultNetworkCallback);
        } catch (Throwable error) {
            // Periodic observation below still detects a changed active network if registration fails.
            defaultNetworkCallback = null;
            recordDiagnostic("default network observer unavailable: " + error.getClass().getSimpleName());
            if (bridgeQueue != null && mainProcess) {
                bridgeQueue.cancelRunnable(retryNetworkObserver);
                bridgeQueue.postRunnable(retryNetworkObserver, NETWORK_OBSERVER_RETRY_MS);
            }
        }
    }

    /** Probe the real WS upgrade on the active non-VPN network, off the bridge queue. */
    private static void scheduleTransportProbe() {
        if (transportProbeInFlight || connectivityManager == null) return;
        long now = SystemClock.elapsedRealtime();
        if (lastTransportProbeAt != 0 && now - lastTransportProbeAt < TRANSPORT_PROBE_INTERVAL_MS) return;
        Network network = connectivityManager.getActiveNetwork();
        NetworkCapabilities capabilities = network == null ? null : connectivityManager.getNetworkCapabilities(network);
        if (capabilities == null
                || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return;
        final long handle = network.getNetworkHandle();
        lastTransportProbeAt = now;
        transportProbeNetworkHandle = handle;
        transportProbeInFlight = true;
        Thread probe = new Thread(() -> {
            boolean secure = probeDomains(network, true);
            boolean cleartext = !secure && probeDomains(network, false);
            DispatchQueue queue = bridgeQueue;
            if (queue == null) return;
            queue.postRunnable(() -> {
                transportProbeInFlight = false;
                if (!bypassEnabled || !RebekkaProxyBootstrap.isRoutingEnabled()
                        || transportProbeNetworkHandle != handle || connectivityManager == null) return;
                Network current = connectivityManager.getActiveNetwork();
                if (current == null || current.getNetworkHandle() != handle) return;
                // No route is not proof that cleartext works; preserve the current mode.
                if (!secure && !cleartext) {
                    recordDiagnostic("transport_probe no_websocket_route");
                    return;
                }
                boolean desired = !secure && cleartext;
                if (plaintextFallback != desired) {
                    plaintextFallback = desired;
                    recordDiagnostic(desired
                            ? "transport_probe cleartext_fallback_available"
                            : "transport_probe secure_websocket_available");
                    requestHealthCheck(0);
                }
            });
        }, "RebekkaWsRouteProbe");
        probe.setDaemon(true);
        probe.start();
    }

    private static boolean probeDomains(Network network, boolean secure) {
        CountDownLatch available = new CountDownLatch(1);
        for (String domain : TRANSPORT_PROBE_DOMAINS) {
            Thread worker = new Thread(() -> {
                if (probeDomain(network, domain, secure)) available.countDown();
            }, "RebekkaWsRouteHostProbe");
            worker.setDaemon(true);
            worker.start();
        }
        try {
            // Bound the total wait even if Android's DNS lookup ignores socket timeouts.
            return available.await(secure ? 6_000L : 4_000L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static boolean probeDomain(Network network, String domain, boolean secure) {
        HttpURLConnection connection = null;
        try {
            String scheme = secure ? "https" : "http";
            URL url = new URL(scheme + "://kws1." + domain + "/apiws");
            connection = (HttpURLConnection) network.openConnection(url);
            connection.setConnectTimeout(TRANSPORT_PROBE_TIMEOUT_MS);
            connection.setReadTimeout(TRANSPORT_PROBE_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Upgrade", "websocket");
            connection.setRequestProperty("Connection", "Upgrade");
            connection.setRequestProperty("Sec-WebSocket-Version", "13");
            byte[] nonce = new byte[16];
            new SecureRandom().nextBytes(nonce);
            connection.setRequestProperty("Sec-WebSocket-Key", Base64.encodeToString(nonce, Base64.NO_WRAP));
            connection.setRequestProperty("Sec-WebSocket-Protocol", "binary");
            connection.setRequestProperty("Origin", "https://web.telegram.org");
            return connection.getResponseCode() == 101;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static void recoverStaleMainConnections() {
        if (!bypassEnabled || !RebekkaProxyBootstrap.isRoutingEnabled() || connectivityManager == null) return;
        long now = SystemClock.elapsedRealtime();
        Network active = connectivityManager.getActiveNetwork();
        NetworkCapabilities capabilities = active == null ? null : connectivityManager.getNetworkCapabilities(active);
        // VALIDATED is deliberately not required: some restricted networks cannot reach
        // Android's connectivity-check host even though the configured transport works.
        if (active == null || capabilities == null
                || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            if (lastObservedNetworkHandle != 0) recoveryPolicy.onNetworkLost(lastObservedNetworkHandle);
            lastObservedNetworkHandle = 0;
            return;
        }
        lastObservedNetworkHandle = active.getNetworkHandle();
        recoveryPolicy.onNetworkAvailable(lastObservedNetworkHandle, now);
        java.util.Map<Integer, Integer> states = ConnectionsManager.getInitializedRebekkaRecoveryStates();
        for (int account : RebekkaAccountRegistry.slots()) {
            Integer state = states.get(account);
            recoveryPolicy.onAccountState(account, state == null ? -1 : state, state != null, now);
        }
        RebekkaBridgeRecoveryPolicy.Decision decision = recoveryPolicy.poll(now, true,
                !ApplicationLoader.mainInterfacePaused, UserConfig.selectedAccount);
        if (decision.accounts.length == 0) return;
        int recovered = ConnectionsManager.recoverRebekkaMainConnections(decision.accounts, decision.connectingOnly);
        if (recovered > 0) {
            recordDiagnostic("main_uplink_reconnect reason=" + decision.reason + " count=" + recovered);
        }
    }

    /** Only schedules observation; resuming an app is not itself proof of a broken uplink. */
    public static void onAppResumed() {
        start();
        bridgeQueue.postRunnable(() -> {
            if (!mainProcess) return;
            RebekkaProxyBootstrap.refreshRoutingForActiveNetwork();
            if (defaultNetworkCallback == null) registerNetworkObserver();
            requestHealthCheck(0);
        });
    }

    /** A fresh active-default-network observation, not the cached Telegram network type. */
    public static boolean isDefaultNetworkAvailableForRecovery() {
        try {
            ConnectivityManager manager = connectivityManager;
            Network active = manager == null ? null : manager.getActiveNetwork();
            NetworkCapabilities capabilities = active == null ? null : manager.getNetworkCapabilities(active);
            return capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void stopNativeBridge() {
        resetReadinessFailures();
        if (!nativeLoaded) {
            return;
        }
        try {
            if (NativeProxy.nativeIsRunning()) {
                NativeProxy.nativeStop();
                recordDiagnostic("bypass disabled; native bridge stop requested");
            }
        } catch (Throwable error) {
            recordDiagnostic("could not stop native bridge: " + error.getClass().getSimpleName()
                    + ": " + error.getMessage());
        }
    }

    private static void resetReadinessFailures() {
        readinessFailures = 0;
        readinessFailureStartedAt = -1L;
        lastReadinessFailureDiagnosticAt = -1L;
    }

    private static void requestHealthCheck(long delay) {
        DispatchQueue queue = bridgeQueue;
        if (queue == null || !bypassEnabled) {
            return;
        }
        queue.postRunnable(() -> {
            if (bypassEnabled && mainProcess && !nativeUnavailable) {
                queue.cancelRunnable(watchdog);
                queue.postRunnable(watchdog, delay);
            }
        });
    }

    private static boolean canConnect() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, PORT), LISTENER_PROBE_TIMEOUT_MS);
            return true;
        } catch (Throwable ignore) {
            return false;
        }
    }

    public static void onNativeLog(String line) {
        recordDiagnostic(line);
    }

    public static void onNativeListening(String ignoredLink) {
        // The upstream tg:// link embeds the secret; never retain it in diagnostics.
        recordDiagnostic("native bridge listener is ready");
        requestHealthCheck(0);
    }

    public static void onNativeError(String message) {
        recordDiagnostic("native bridge error: " + message);
        requestHealthCheck(STARTUP_RETRY_DELAY_MS);
    }

    public static void onNativeStopped() {
        recordDiagnostic("worker_stopped");
        requestHealthCheck(STARTUP_RETRY_DELAY_MS);
    }

    private static void recordDiagnostic(String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        if (value.length() > MAX_DIAGNOSTIC_LINE_LENGTH) {
            value = "bridge diagnostic omitted: too long";
        }
        String sanitized = value.replace('\n', ' ').replace('\r', ' ')
                .replace(PROXY_SECRET, "[redacted]")
                .replace(RAW_SECRET, "[redacted]")
                .replaceAll("(?i)[a-f0-9]{32,}", "[redacted]")
                .replaceAll("(?i)(secret|api_hash|password)([=:\\s]+)[^\\s&]+", "$1$2[redacted]");
        synchronized (diagnostics) {
            if (diagnostics.size() == MAX_DIAGNOSTIC_LINES) {
                diagnostics.removeFirst();
            }
            long now = SystemClock.elapsedRealtime();
            diagnostics.addLast(now + " " + sanitized);
            if (BuildVars.LOGS_ENABLED && (lastDiagnosticLogTime == 0
                    || now - lastDiagnosticLogTime >= DIAGNOSTIC_LOG_INTERVAL_MS)) {
                FileLog.d("Rebekka TG WS: " + sanitized);
                lastDiagnosticLogTime = now;
            }
        }
    }

    public static String getRecentDiagnostics() {
        synchronized (diagnostics) {
            StringBuilder result = new StringBuilder();
            for (String line : diagnostics) {
                result.append(line).append('\n');
            }
            return result.toString();
        }
    }

    private static boolean isMainProcess() {
        String packageName = ApplicationLoader.applicationContext.getPackageName();
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                return packageName.equals(Application.getProcessName());
            }
            try (FileInputStream stream = new FileInputStream("/proc/self/cmdline")) {
                byte[] value = new byte[256];
                int length = stream.read(value);
                if (length > 0) {
                    int end = 0;
                    while (end < length && value[end] != 0) {
                        end++;
                    }
                    return packageName.equals(new String(value, 0, end, StandardCharsets.UTF_8));
                }
            }
        } catch (Throwable ignore) {
        }
        return true;
    }
}
