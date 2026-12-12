package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import org.telegram.messenger.rebekka.CallDiagnosticTrace;
import org.telegram.messenger.rebekka.CallNativeLogSummary;

import java.io.File;
import java.io.FileDescriptor;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;

/** A private, local-only single-call snapshot. No network, metrics, FileLog or raw error strings. */
public final class RebekkaCallDiagnostics {
    private static final String PREFS = "rebekka_call_diagnostics_v1";
    private static final String SNAPSHOT = "last_call";
    private static final String NATIVE_SNAPSHOT = "last_native_summary";
    private static final CallDiagnosticTrace TRACE = new CallDiagnosticTrace(SystemClock::elapsedRealtime);
    private static final CallNativeLogSummary.Session NATIVE_SUMMARY = new CallNativeLogSummary.Session();
    private static boolean loaded;
    private static int recordingAccount = -1;
    private static final CallNativeLogSummary.PrivateFileAccess PRIVATE_LOG_ACCESS = new CallNativeLogSummary.PrivateFileAccess() {
        @Override public boolean isDirectoryNoFollow(File file) throws IOException {
            try { return OsConstants.S_ISDIR(Os.lstat(file.getPath()).st_mode); }
            catch (ErrnoException ignored) { throw new IOException(); }
        }
        @Override public boolean isRegularNoFollow(File file) throws IOException {
            try { return OsConstants.S_ISREG(Os.lstat(file.getPath()).st_mode); }
            catch (ErrnoException ignored) { throw new IOException(); }
        }
        @Override public InputStream openRegularNoFollow(File file) throws IOException {
            FileDescriptor descriptor = null;
            try {
                descriptor = Os.open(file.getPath(), OsConstants.O_RDONLY | OsConstants.O_NOFOLLOW | OsConstants.O_CLOEXEC | OsConstants.O_NONBLOCK, 0);
                if (!OsConstants.S_ISREG(Os.fstat(descriptor).st_mode)) throw new IOException();
                // Public FileInputStream(FileDescriptor) does not own/close that FD on Android.
                // AutoCloseInputStream owns the duplicate; finally always closes the original.
                return new BufferedInputStream(new ParcelFileDescriptor.AutoCloseInputStream(
                        ParcelFileDescriptor.dup(descriptor)), 4096);
            } catch (ErrnoException ignored) { throw new IOException(); }
            finally {
                if (descriptor != null) try { Os.close(descriptor); } catch (ErrnoException ignored) { }
            }
        }
    };

    private RebekkaCallDiagnostics() { }

    public static boolean isAvailable(int account) {
        try {
            if (!org.telegram.messenger.RebekkaAccountRegistry.contains(account)) return false;
            UserConfig config = UserConfig.getInstance(account);
            return config.isClientActivated() && config.getClientUserId() == 946525433L;
        } catch (RuntimeException ignored) { return false; }
    }

    private static SharedPreferences preferences() {
        try {
            Context context = ApplicationLoader.applicationContext;
            return context == null ? null : context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        } catch (RuntimeException ignored) { return null; }
    }

    private static void load() {
        if (loaded) return;
        SharedPreferences preferences = preferences();
        if (preferences == null) return;
        loaded = true;
        try {
            String saved = preferences.getString(SNAPSHOT, "");
            if (!saved.isEmpty() && TRACE.restore(saved)) {
                String nativeSaved = preferences.getString(NATIVE_SNAPSHOT, "");
                NATIVE_SUMMARY.restore(nativeSaved);
                if (!nativeSaved.isEmpty() && NATIVE_SUMMARY.snapshot().isEmpty()) {
                    preferences.edit().remove(NATIVE_SNAPSHOT).apply();
                }
            } else {
                NATIVE_SUMMARY.clear();
                preferences.edit().remove(SNAPSHOT).remove(NATIVE_SNAPSHOT).apply();
            }
        } catch (RuntimeException ignored) {
            NATIVE_SUMMARY.clear();
            try { preferences.edit().remove(SNAPSHOT).remove(NATIVE_SNAPSHOT).apply(); }
            catch (RuntimeException ignoredAgain) { /* Diagnostics must never interfere with a call. */ }
        }
    }

    private static void persist() {
        try {
            SharedPreferences preferences = preferences();
            if (preferences == null) return;
            loaded = true;
            String snapshot = TRACE.snapshot();
            SharedPreferences.Editor editor = preferences.edit();
            if (snapshot.isEmpty()) editor.remove(SNAPSHOT); else editor.putString(SNAPSHOT, snapshot);
            String nativeSnapshot = NATIVE_SUMMARY.snapshot();
            if (nativeSnapshot.isEmpty()) editor.remove(NATIVE_SNAPSHOT); else editor.putString(NATIVE_SNAPSHOT, nativeSnapshot);
            editor.apply();
        } catch (RuntimeException ignored) { /* No raw error, logging or call failure on storage trouble. */ }
    }

    public static synchronized long begin(boolean outgoing, boolean mainBypass, boolean callBypass) {
        return begin(UserConfig.selectedAccount, outgoing, mainBypass, callBypass);
    }

    public static synchronized long begin(int account, boolean outgoing, boolean mainBypass, boolean callBypass) {
        if (!isAvailable(account)) return 0;
        try {
            recordingAccount = account;
            load();
            loaded = true; // A late Context must never restore over an already begun session.
            long token = TRACE.begin(outgoing, mainBypass, callBypass);
            NATIVE_SUMMARY.begin(token);
            persist();
            return token;
        } catch (RuntimeException ignored) { return 0; }
    }

    public static synchronized void mark(long token, CallDiagnosticTrace.Event event) {
        if (token == 0 || !isAvailable(recordingAccount)) return;
        try { load(); if (TRACE.mark(token, event)) persist(); }
        catch (RuntimeException ignored) { }
    }

    public static synchronized void state(long token, int state) {
        if (token == 0 || !isAvailable(recordingAccount)) return;
        try { load(); if (TRACE.state(token, state)) persist(); }
        catch (RuntimeException ignored) { }
    }

    public static synchronized void uiState(long token, int state) {
        if (token == 0 || !isAvailable(recordingAccount)) return;
        try { load(); if (TRACE.uiState(token, state)) persist(); }
        catch (RuntimeException ignored) { }
    }

    public static synchronized String report() {
        return report(UserConfig.selectedAccount);
    }

    public static synchronized String report(int account) {
        if (!isAvailable(account)) return "Диагностика недоступна.";
        try { load(); return TRACE.report() + NATIVE_SUMMARY.report(); }
        catch (RuntimeException ignored) { return "Диагностика недоступна."; }
    }

    /** Only the known engine whitelist is retained, never arbitrary protocol text. */
    public static synchronized void nativeEngine(long token, String version) {
        if (token == 0 || !isAvailable(recordingAccount)) return;
        try { NATIVE_SUMMARY.engine(token, version); }
        catch (RuntimeException ignored) { }
    }

    /** Called after native.stop(): bounded private-file IO runs off the call/UI thread. */
    public static void captureNativeLogAfterStop(long token, String path) {
        final CallNativeLogSummary.Engine engine;
        final File cache;
        synchronized (RebekkaCallDiagnostics.class) {
            if (token == 0 || !isAvailable(recordingAccount)) return;
            Context context = ApplicationLoader.applicationContext;
            if (context == null) return;
            try {
                cache = context.getCacheDir();
                engine = NATIVE_SUMMARY.schedule(token);
            } catch (RuntimeException ignored) { return; }
            if (engine == null) return;
        }
        try {
            Utilities.globalQueue.postRunnable(() -> {
                synchronized (RebekkaCallDiagnostics.class) {
                    if (!isAvailable(recordingAccount) || !NATIVE_SUMMARY.awaiting(token)) return;
                }
                CallNativeLogSummary.Result result = CallNativeLogSummary.read(cache, path, engine, PRIVATE_LOG_ACCESS);
                synchronized (RebekkaCallDiagnostics.class) {
                    if (!isAvailable(recordingAccount) || !NATIVE_SUMMARY.complete(token, result)) return;
                    persist();
                }
            }, 250); // Let native holder/log-sink destruction unwind after the stop latch.
        } catch (RuntimeException ignored) { /* Observation must never fail a completed call. */ }
    }

    public static synchronized void clear() {
        try { load(); loaded = true; TRACE.clear(); NATIVE_SUMMARY.clear(); persist(); }
        catch (RuntimeException ignored) { }
    }
}
