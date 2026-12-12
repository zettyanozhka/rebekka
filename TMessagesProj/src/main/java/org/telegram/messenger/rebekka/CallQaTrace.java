package org.telegram.messenger.rebekka;

import java.util.EnumMap;
import java.util.Map;

/** Closed, bounded, single-call QA values only. No identifiers or arbitrary text are accepted. */
public final class CallQaTrace {
    public static final int MAX_CHARS = 16384;
    public static final int MAX_COUNT = 255;
    private static final long MAX_ELAPSED = 604800000L;
    public interface Clock { long elapsedRealtime(); }
    public enum Phase { LOG_PATH_NONEMPTY, NATIVE_CONSTRUCTOR_ENTERED, NATIVE_CONSTRUCTOR_RETURNED, NATIVE_INSTANCE_PRESENT }
    private static final class Entry {
        final long elapsed;
        int count = 1;
        Entry(long elapsed) { this.elapsed = elapsed; }
    }
    private final Clock clock;
    private final EnumMap<CallDiagnosticTrace.Event, Entry> events = new EnumMap<>(CallDiagnosticTrace.Event.class);
    private final EnumMap<Phase, Boolean> phases = new EnumMap<>(Phase.class);
    private long generation, started, lastElapsed;
    private boolean active, outgoing, mainBypass, callBypass;
    private int rtcTurn = -1, rtcStun = -1, legacyUdp = -1, legacyTcp = -1;

    public CallQaTrace(Clock clock) {
        if (clock == null) throw new IllegalArgumentException("clock required");
        this.clock = clock;
    }

    /** Both checks must pass. This is a diagnostic guard, not device attestation. */
    public static boolean permitted(boolean buildEnabled, String hardware, String product, String fingerprint) {
        return buildEnabled && ("ranchu".equals(hardware) || "goldfish".equals(hardware))
                && product != null && product.startsWith("sdk_")
                && fingerprint != null && (fingerprint.startsWith("google/sdk_")
                || fingerprint.startsWith("generic/sdk_") || fingerprint.startsWith("Android/sdk_"));
    }

    public synchronized long begin(boolean outgoing, boolean mainBypass, boolean callBypass) {
        generation = generation == Long.MAX_VALUE ? 1 : generation + 1;
        events.clear(); phases.clear();
        rtcTurn = rtcStun = legacyUdp = legacyTcp = -1;
        this.outgoing = outgoing; this.mainBypass = mainBypass; this.callBypass = callBypass;
        started = clock.elapsedRealtime(); lastElapsed = 0; active = true;
        events.put(CallDiagnosticTrace.Event.SESSION_BEGIN, new Entry(0));
        return generation;
    }

    private boolean current(long token) { return active && token != 0 && token == generation; }
    private long elapsed() {
        long now = clock.elapsedRealtime();
        long value = now >= started ? now - started : lastElapsed;
        if (value < 0) value = MAX_ELAPSED;
        lastElapsed = Math.max(lastElapsed, Math.min(MAX_ELAPSED, value));
        return lastElapsed;
    }

    public synchronized boolean mark(long token, CallDiagnosticTrace.Event event) {
        if (!current(token) || event == null || event == CallDiagnosticTrace.Event.SESSION_BEGIN) return false;
        Entry entry = events.get(event);
        if (entry == null) events.put(event, new Entry(elapsed()));
        else if (entry.count < MAX_COUNT) entry.count++;
        else return false;
        if (event == CallDiagnosticTrace.Event.CALL_ENDED || event == CallDiagnosticTrace.Event.CALL_FAILED
                || event == CallDiagnosticTrace.Event.SERVICE_DESTROYED) active = false;
        return true;
    }

    public synchronized boolean phase(long token, Phase phase, boolean value) {
        if (!current(token) || phase == null || phases.containsKey(phase)) return false;
        phases.put(phase, value);
        return true;
    }

    /** Counts describe exactly the mapped endpoints passed into the native constructor. */
    public synchronized boolean candidates(long token, int turn, int stun, int udp, int tcp) {
        if (!current(token) || rtcTurn != -1 || turn < 0 || stun < 0 || udp < 0 || tcp < 0
                || turn > MAX_COUNT || stun > MAX_COUNT || udp > MAX_COUNT || tcp > MAX_COUNT
                || (long) turn + stun + udp + tcp > MAX_COUNT) return false;
        rtcTurn = turn; rtcStun = stun; legacyUdp = udp; legacyTcp = tcp;
        return true;
    }

    public synchronized String snapshot() {
        if (events.isEmpty()) return "";
        StringBuilder out = new StringBuilder(2048);
        out.append("RKC_QA_V1\nactive=").append(active ? 1 : 0)
                .append("\noutgoing=").append(outgoing ? 1 : 0)
                .append("\nmain_bypass=").append(mainBypass ? 1 : 0)
                .append("\ncall_bypass=").append(callBypass ? 1 : 0).append('\n');
        for (Phase phase : Phase.values()) {
            Boolean value = phases.get(phase);
            out.append(phase.name().toLowerCase(java.util.Locale.ROOT)).append('=')
                    .append(value == null ? -1 : value ? 1 : 0).append('\n');
        }
        out.append("rtc_turn=").append(rtcTurn).append("\nrtc_stun=").append(rtcStun)
                .append("\nlegacy_udp=").append(legacyUdp).append("\nlegacy_tcp=").append(legacyTcp).append('\n');
        // Enum order is fixed, each row is first elapsed milliseconds and a saturated count.
        for (Map.Entry<CallDiagnosticTrace.Event, Entry> item : events.entrySet()) {
            out.append(item.getKey().name()).append(':').append(item.getValue().elapsed)
                    .append(':').append(item.getValue().count).append('\n');
        }
        return out.length() <= MAX_CHARS ? out.toString() : "";
    }
}
