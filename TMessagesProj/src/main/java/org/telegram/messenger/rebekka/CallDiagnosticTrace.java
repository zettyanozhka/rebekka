package org.telegram.messenger.rebekka;

import java.util.ArrayList;
import java.util.List;

/** Local, bounded and deliberately string-free call diagnostics. No call/account identifier is accepted. */
public final class CallDiagnosticTrace {
    public static final int MAX_ENTRIES = 64;
    public static final int MAX_CHARS = 8192;
    public static final long MAX_ELAPSED_MS = 7L * 24 * 60 * 60 * 1000;

    public interface Clock { long elapsedRealtime(); }

    /** Do not add arbitrary text, addresses, RPC errors or identifiers to these events. */
    public enum Event {
        SESSION_BEGIN, REQUEST_CALL_SENT, REQUEST_CALL_OK, REQUEST_CALL_FAILED,
        UPDATE_ROUTED, UPDATE_ACCOUNT_MISMATCH, UPDATE_NO_USER, UPDATE_CALL_MISMATCH, UPDATE_NULL,
        UPDATE_PENDING, UPDATE_RECEIVED, UPDATE_REQUESTED, UPDATE_WAITING, UPDATE_ACCEPTED,
        UPDATE_CONFIRMED, UPDATE_DISCARDED, UPDATE_ACCEPTED_RECEIVED, ACCEPT_CALL_SENT, ACCEPT_CALL_OK, ACCEPT_CALL_FAILED,
        ACCEPTED_PROCESSING, KEY_EXCHANGE_STARTED, KEY_EXCHANGE_OK, KEY_EXCHANGE_FAILED,
        CONFIRM_CALL_SENT, CONFIRM_CALL_OK, CONFIRM_CALL_FAILED,
        ROUTE_SETUP_STARTED, ROUTE_ACCESS_OK, ROUTE_ACCESS_FAILED, ROUTE_READY, ROUTE_FAILED,
        NATIVE_START, NATIVE_STARTED, NATIVE_FAILED, SIGNALING_QUEUED, SIGNALING_DELIVERED,
        MEDIA_NATIVE_UDP, MEDIA_NATIVE_TCP, MEDIA_WS_OPEN, MEDIA_SERVER_READY, MEDIA_WS_SENT,
        MEDIA_WS_RECEIVED, MEDIA_NATIVE_RETURNED, MEDIA_CHANNEL_FAILED,
        SIGNALING_NATIVE_EMITTED, SIGNALING_SEND_OK, SIGNALING_SEND_FAILED,
        RECEIVE_TIMEOUT, RING_TIMEOUT, CONNECTION_TIMEOUT, STALE_CALLBACK_IGNORED,
        SERVICE_DESTROYED, CALL_ENDED, CALL_FAILED,
        SERVICE_STATE_NONE, SERVICE_STATE_WAIT_INIT, SERVICE_STATE_WAIT_INIT_ACK, SERVICE_STATE_ESTABLISHED,
        SERVICE_STATE_FAILED, SERVICE_STATE_RECONNECTING, SERVICE_STATE_CREATING, SERVICE_STATE_HANGING_UP,
        SERVICE_STATE_ENDED, SERVICE_STATE_EXCHANGING_KEYS, SERVICE_STATE_WAITING, SERVICE_STATE_REQUESTING,
        SERVICE_STATE_WAITING_INCOMING, SERVICE_STATE_RINGING, SERVICE_STATE_BUSY, SERVICE_STATE_UNKNOWN,
        UI_STATE_NONE, UI_STATE_WAIT_INIT, UI_STATE_WAIT_INIT_ACK, UI_STATE_ESTABLISHED, UI_STATE_FAILED,
        UI_STATE_RECONNECTING, UI_STATE_CREATING, UI_STATE_HANGING_UP, UI_STATE_ENDED, UI_STATE_EXCHANGING_KEYS,
        UI_STATE_WAITING, UI_STATE_REQUESTING, UI_STATE_WAITING_INCOMING, UI_STATE_RINGING, UI_STATE_BUSY, UI_STATE_UNKNOWN
    }

    public enum State {
        NONE, WAIT_INIT, WAIT_INIT_ACK, ESTABLISHED, FAILED, RECONNECTING, CREATING,
        HANGING_UP, ENDED, EXCHANGING_KEYS, WAITING, REQUESTING, WAITING_INCOMING, RINGING, BUSY, UNKNOWN
    }

    private static final class Entry {
        final long elapsed;
        final Event event;
        Entry(long elapsed, Event event) { this.elapsed = elapsed; this.event = event; }
    }

    private final Clock clock;
    private final List<Entry> entries = new ArrayList<>();
    private long generation, startedAt, lastElapsed;
    private boolean outgoing, mainBypass, callBypass, active, ended, restored;
    private State serviceState = State.NONE, uiState = State.NONE;

    public CallDiagnosticTrace(Clock clock) {
        if (clock == null) throw new IllegalArgumentException("clock required");
        this.clock = clock;
    }

    /** Starts a new single-call snapshot, invalidating every previous callback token. */
    public synchronized long begin(boolean outgoing, boolean mainBypass, boolean callBypass) {
        invalidate();
        entries.clear();
        this.outgoing = outgoing;
        this.mainBypass = mainBypass;
        this.callBypass = callBypass;
        serviceState = uiState = State.NONE;
        startedAt = clock.elapsedRealtime();
        lastElapsed = 0;
        active = true;
        ended = restored = false;
        entries.add(new Entry(0, Event.SESSION_BEGIN));
        return generation;
    }

    public synchronized boolean mark(long token, Event event) {
        if (!current(token) || event == null || event == Event.SESSION_BEGIN) return false;
        if (!entries.isEmpty() && entries.get(entries.size() - 1).event == event) return false;
        add(event);
        if (event == Event.CALL_ENDED || event == Event.CALL_FAILED || event == Event.SERVICE_DESTROYED) {
            active = false;
            ended = true;
        }
        return true;
    }

    public synchronized boolean state(long token, int state) {
        if (!current(token)) return false;
        State next = stateName(state);
        if (serviceState == next) return false;
        serviceState = next;
        add(Event.valueOf("SERVICE_STATE_" + next.name()));
        return true;
    }

    public synchronized boolean uiState(long token, int state) {
        if (!current(token)) return false;
        State next = stateName(state);
        if (uiState == next) return false;
        uiState = next;
        add(Event.valueOf("UI_STATE_" + next.name()));
        return true;
    }

    private boolean current(long token) { return active && token != 0 && token == generation; }

    private void add(Event event) {
        long now = clock.elapsedRealtime();
        long elapsed = now >= startedAt ? now - startedAt : lastElapsed;
        // Avoid overflow and clock rollback; durations are relative and never wall-clock timestamps.
        if (elapsed < 0) elapsed = MAX_ELAPSED_MS;
        elapsed = Math.max(lastElapsed, Math.min(MAX_ELAPSED_MS, elapsed));
        lastElapsed = elapsed;
        if (entries.size() == MAX_ENTRIES) entries.remove(1); // Keep begin plus the most recent 63 events.
        entries.add(new Entry(elapsed, event));
    }

    private void invalidate() { generation = generation == Long.MAX_VALUE ? 1 : generation + 1; }

    public synchronized void clear() {
        invalidate();
        entries.clear();
        active = ended = restored = false;
        serviceState = uiState = State.NONE;
        lastElapsed = 0;
    }

    /** A strict private-storage format, not a general log parser. The generation is never persisted. */
    public synchronized String snapshot() {
        if (entries.isEmpty()) return "";
        StringBuilder out = new StringBuilder(2048);
        out.append("RKC_DIAG_V1\nF:").append(outgoing ? '1' : '0').append(':')
                .append(mainBypass ? '1' : '0').append(':').append(callBypass ? '1' : '0')
                .append("\nS:").append(serviceState.name()).append("\nU:").append(uiState.name())
                .append("\nX:").append(ended ? '1' : '0').append('\n');
        for (Entry entry : entries) out.append(entry.elapsed).append(':').append(entry.event.name()).append('\n');
        return out.length() <= MAX_CHARS ? out.toString() : "";
    }

    /** Restored snapshots are frozen: a process restart cannot resume an old monotonic-clock session. */
    public synchronized boolean restore(String saved) {
        clear();
        if (saved == null || saved.length() == 0 || saved.length() > MAX_CHARS) return false;
        try {
            String[] lines = saved.split("\n", -1);
            if (lines.length < 7 || lines.length > MAX_ENTRIES + 6 || !"RKC_DIAG_V1".equals(lines[0])
                    || !lines[1].matches("F:[01]:[01]:[01]") || !"".equals(lines[lines.length - 1])) return false;
            if (!lines[2].startsWith("S:") || !lines[3].startsWith("U:") || !lines[4].matches("X:[01]")) return false;
            State parsedService = State.valueOf(lines[2].substring(2));
            State parsedUi = State.valueOf(lines[3].substring(2));
            boolean parsedEnded = lines[4].charAt(2) == '1';
            List<Entry> parsed = new ArrayList<>();
            long previous = 0;
            for (int i = 5; i < lines.length - 1; i++) {
                int colon = lines[i].indexOf(':');
                if (colon < 1 || colon > 9) return false;
                String duration = lines[i].substring(0, colon);
                if (!duration.matches("0|[1-9][0-9]{0,8}")) return false;
                long elapsed = Long.parseLong(duration);
                if (elapsed < previous || elapsed > MAX_ELAPSED_MS) return false;
                Event event = Event.valueOf(lines[i].substring(colon + 1));
                if (i == 5 ? event != Event.SESSION_BEGIN || elapsed != 0 : event == Event.SESSION_BEGIN) return false;
                boolean terminal = event == Event.CALL_ENDED || event == Event.CALL_FAILED || event == Event.SERVICE_DESTROYED;
                if (terminal && (!parsedEnded || i != lines.length - 2)) return false;
                parsed.add(new Entry(elapsed, event));
                previous = elapsed;
            }
            if (parsed.isEmpty() || parsed.size() > MAX_ENTRIES) return false;
            Event last = parsed.get(parsed.size() - 1).event;
            if (parsedEnded && last != Event.CALL_ENDED && last != Event.CALL_FAILED && last != Event.SERVICE_DESTROYED) return false;
            outgoing = lines[1].charAt(2) == '1';
            mainBypass = lines[1].charAt(4) == '1';
            callBypass = lines[1].charAt(6) == '1';
            serviceState = parsedService;
            uiState = parsedUi;
            ended = parsedEnded;
            restored = true;
            entries.addAll(parsed);
            lastElapsed = previous;
            return true;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    /** Only generic labels, boolean switches, relative durations and the closed enum whitelist. */
    public synchronized String report() {
        if (entries.isEmpty()) return "Диагностика звонка пока пуста.";
        StringBuilder out = new StringBuilder(2048);
        out.append("Диагностика Rebekka — только на этом устройстве\n")
                .append("Направление: ").append(outgoing ? "исходящий" : "входящий")
                .append("\nОсновной обход: ").append(mainBypass ? "вкл" : "выкл")
                .append("\nОбход для звонков: ").append(callBypass ? "вкл" : "выкл")
                .append("\nСостояние сервиса: ").append(serviceState.name())
                .append("\nСостояние экрана: ").append(uiState.name())
                .append("\nОтчёт: ").append(restored ? "сохранённый снимок" : ended ? "завершён" : "текущий")
                .append("\nВремя ниже — миллисекунды от начала звонка.\n");
        for (Entry entry : entries) out.append('+').append(entry.elapsed).append(" ms  ").append(entry.event.name()).append('\n');
        return out.length() <= MAX_CHARS ? out.toString() : "Диагностика недоступна.";
    }

    public static State stateName(int state) {
        switch (state) {
            case 1: return State.WAIT_INIT;
            case 2: return State.WAIT_INIT_ACK;
            case 3: return State.ESTABLISHED;
            case 4: return State.FAILED;
            case 5: return State.RECONNECTING;
            case 6: return State.CREATING;
            case 10: return State.HANGING_UP;
            case 11: return State.ENDED;
            case 12: return State.EXCHANGING_KEYS;
            case 13: return State.WAITING;
            case 14: return State.REQUESTING;
            case 15: return State.WAITING_INCOMING;
            case 16: return State.RINGING;
            case 17: return State.BUSY;
            default: return State.UNKNOWN;
        }
    }
}
