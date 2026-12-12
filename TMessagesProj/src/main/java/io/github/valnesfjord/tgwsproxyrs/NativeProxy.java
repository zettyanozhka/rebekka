/*
 * JNI ABI for the Android library from tg-ws-proxy-rs v2.5.6.
 * The class and method names are fixed by the upstream native library.
 */
package io.github.valnesfjord.tgwsproxyrs;

import android.system.ErrnoException;
import android.system.Os;

import org.telegram.messenger.RebekkaWsBridge;

public final class NativeProxy {
    static {
        try {
            // The server's info banner includes the secret; route decisions do not.
            Os.setenv("RUST_LOG", "warn,tg_ws_proxy_rs::proxy=info", true);
        } catch (ErrnoException ignored) {
            // --quiet remains the safe fallback when the filter cannot be installed.
        }
        System.loadLibrary("tg_ws_proxy_jni");
    }

    private NativeProxy() {
    }

    public static void load() {
    }

    public static native String nativeStart(String args);
    public static native void nativeStop();
    public static native boolean nativeIsRunning();

    public static void onNativeLog(String line) {
        RebekkaWsBridge.onNativeLog(line);
    }

    public static void onNativeListening(String link) {
        RebekkaWsBridge.onNativeListening(link);
    }

    public static void onNativeError(String message) {
        RebekkaWsBridge.onNativeError(message);
    }

    public static void onNativeStopped() {
        RebekkaWsBridge.onNativeStopped();
    }
}
