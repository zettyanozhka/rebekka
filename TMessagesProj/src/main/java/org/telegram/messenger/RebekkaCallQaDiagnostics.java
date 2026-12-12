package org.telegram.messenger;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;

import org.telegram.messenger.rebekka.CallDiagnosticTrace;
import org.telegram.messenger.rebekka.CallQaTrace;
import org.telegram.messenger.voip.Instance;

/** Dedicated default-off emulator snapshot. No UI, network, FileLog, or account preferences. */
public final class RebekkaCallQaDiagnostics {
    private static final String PREFS = "rebekka_call_qa_v1";
    private static final String SNAPSHOT = "snapshot";
    private static final CallQaTrace TRACE = new CallQaTrace(SystemClock::elapsedRealtime);
    private RebekkaCallQaDiagnostics() { }

    public static boolean enabled() {
        return CallQaTrace.permitted(BuildConfig.REBEKKA_CALL_QA_TRACE,
                Build.HARDWARE, Build.PRODUCT, Build.FINGERPRINT);
    }

    private static void persist() {
        Context context = ApplicationLoader.applicationContext;
        if (context == null) return;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(SNAPSHOT, TRACE.snapshot()).apply();
    }

    public static synchronized long begin(boolean outgoing, boolean mainBypass, boolean callBypass) {
        if (!enabled() || ApplicationLoader.applicationContext == null) return 0;
        try {
            long token = TRACE.begin(outgoing, mainBypass, callBypass);
            persist();
            return token;
        } catch (Throwable ignored) { return 0; }
    }

    public static synchronized void mark(long token, CallDiagnosticTrace.Event event) {
        if (token == 0 || !enabled()) return;
        try { if (TRACE.mark(token, event)) persist(); }
        catch (Throwable ignored) { /* QA must never change a call. */ }
    }

    public static synchronized void phase(long token, CallQaTrace.Phase phase, boolean value) {
        if (token == 0 || !enabled()) return;
        try { if (TRACE.phase(token, phase, value)) persist(); }
        catch (Throwable ignored) { /* QA must never change a call. */ }
    }

    public static synchronized void state(long token, int state, boolean ui) {
        if (token == 0 || !enabled()) return;
        try {
            CallDiagnosticTrace.Event event = CallDiagnosticTrace.Event.valueOf(
                    (ui ? "UI_STATE_" : "SERVICE_STATE_") + CallDiagnosticTrace.stateName(state).name());
            if (TRACE.mark(token, event)) persist();
        } catch (Throwable ignored) { /* Only the closed state whitelist is recorded. */ }
    }

    public static synchronized void candidates(long token, Instance.Endpoint[] endpoints) {
        if (token == 0 || !enabled() || endpoints == null || endpoints.length > CallQaTrace.MAX_COUNT) return;
        try {
            int turn = 0, stun = 0, udp = 0, tcp = 0;
            for (Instance.Endpoint endpoint : endpoints) {
                if (endpoint == null) continue;
                if (endpoint.isRtc) { if (endpoint.turn) turn++; else stun++; }
                else if (endpoint.tcp || endpoint.type == Instance.ENDPOINT_TYPE_TCP_RELAY) tcp++;
                else udp++;
            }
            if (TRACE.candidates(token, turn, stun, udp, tcp)) persist();
        } catch (Throwable ignored) { /* Do not inspect or record endpoint addresses or credentials. */ }
    }
}
