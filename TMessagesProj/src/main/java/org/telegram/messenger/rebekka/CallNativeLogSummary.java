package org.telegram.messenger.rebekka;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/** Closed observations only. Never retains a path, line, payload, address or native error text. */
public final class CallNativeLogSummary {
    public static final int MAX_BYTES = 512 * 1024;
    public static final int MAX_LINES = 8192;
    public static final int MAX_LINE_BYTES = 2048;
    public static final int MAX_COUNT = 255;
    public static final int MAX_SNAPSHOT_CHARS = 2048;

    public enum Engine {
        UNKNOWN, V2_4_4, V2_7_7, V5, V7, V8, V9, V10, V11, V12, V13;
        public static Engine fromVersion(String version) {
            if ("2.4.4".equals(version)) return V2_4_4;
            if ("2.7.7".equals(version)) return V2_7_7;
            if ("5.0.0".equals(version)) return V5;
            if ("7.0.0".equals(version)) return V7;
            if ("8.0.0".equals(version)) return V8;
            if ("9.0.0".equals(version)) return V9;
            if ("10.0.0".equals(version)) return V10;
            if ("11.0.0".equals(version)) return V11;
            if ("12.0.0".equals(version)) return V12;
            if ("13.0.0".equals(version)) return V13;
            return UNKNOWN;
        }
    }
    public enum Status { UNAVAILABLE, REJECTED, EMPTY, READ, PARTIAL, IO_ERROR }
    /** Platform adapter must use no-follow metadata and a no-follow regular-file open. */
    public interface PrivateFileAccess {
        boolean isDirectoryNoFollow(File file) throws IOException;
        boolean isRegularNoFollow(File file) throws IOException;
        InputStream openRegularNoFollow(File file) throws IOException;
    }
    public enum Marker {
        SCTP_SEND_OBSERVED, SCTP_PENDING_OBSERVED, SIGNALING_CONNECTION_UNAVAILABLE,
        SIGNALING_DECRYPT_FAILED, SIGNALING_DECOMPRESS_FAILED,
        REMOTE_INITIAL_SETUP_LOG_OBSERVED, REMOTE_CANDIDATES_LOG_OBSERVED,
        LOCAL_INITIAL_SETUP_LOG_OBSERVED, LOCAL_CANDIDATES_LOG_OBSERVED,
        REFLECTOR_READY_LOG_OBSERVED, DTLS_SETUP_LOG_OBSERVED,
        DTLS_HANDSHAKE_LOG_OBSERVED, DTLS_ERROR_LOG_OBSERVED,
        NATIVE_CONNECTED_LOG_OBSERVED, NATIVE_TIMEOUT_LOG_OBSERVED
    }

    public static final class Result {
        public final Engine engine;
        public final Status status;
        public final boolean byteLimit, lineLimit, longLineSkipped;
        private final int[] counts;

        private Result(Engine engine, Status status, boolean bytes, boolean lines, boolean longLine, int[] counts) {
            this.engine = engine == null ? Engine.UNKNOWN : engine;
            this.status = status;
            byteLimit = bytes; lineLimit = lines; longLineSkipped = longLine;
            this.counts = counts.clone();
        }
        public int count(Marker marker) { return counts[marker.ordinal()]; }
        public String snapshot() {
            StringBuilder out = new StringBuilder("RKC_NATIVE_V1\n");
            out.append(engine.name()).append('\n').append(status.name()).append('\n')
                    .append(byteLimit ? '1' : '0').append(lineLimit ? '1' : '0')
                    .append(longLineSkipped ? '1' : '0').append('\n');
            for (int count : counts) out.append(count).append('\n');
            return out.toString();
        }
        public String report() {
            StringBuilder out = new StringBuilder("\nНаблюдения native-журнала (локально):\n");
            out.append("ENGINE=").append(engine.name()).append(" STATUS=").append(status.name())
                    .append(" BYTE_LIMIT=").append(byteLimit ? '1' : '0')
                    .append(" LINE_LIMIT=").append(lineLimit ? '1' : '0')
                    .append(" LONG_LINE_SKIPPED=").append(longLineSkipped ? '1' : '0').append('\n');
            out.append("Маркеры — не доказательство выполнения этапа или звука.\n")
                    .append("INITIAL_SETUP_LOG_OBSERVED не означает remoteParamsSet.\n")
                    .append("Отсутствие маркера не доказывает отсутствие события; журнал мог быть неполным.\n");
            for (Marker marker : Marker.values()) {
                out.append(marker.name()).append('=').append(count(marker)).append('\n');
            }
            return out.toString();
        }
    }

    /** Owns only a monotonic call token and closed summary. A new call/clear rejects late work. */
    public static final class Session {
        private long token;
        private Engine engine = Engine.UNKNOWN;
        private boolean scheduled;
        private Result result;
        public synchronized void begin(long token) {
            this.token = token; engine = Engine.UNKNOWN; scheduled = false; result = null;
        }
        public synchronized void clear() { begin(0); }
        public synchronized void engine(long token, String version) {
            if (token != 0 && token == this.token && !scheduled) engine = Engine.fromVersion(version);
        }
        public synchronized Engine schedule(long token) {
            if (token == 0 || token != this.token || scheduled) return null;
            scheduled = true;
            return engine;
        }
        public synchronized boolean awaiting(long token) {
            return token != 0 && token == this.token && scheduled && result == null;
        }
        public synchronized boolean complete(long token, Result result) {
            if (!awaiting(token) || result == null) return false;
            this.result = result;
            return true;
        }
        public synchronized void restore(String saved) { clear(); result = parseSnapshot(saved); }
        public synchronized String snapshot() { return result == null ? "" : result.snapshot(); }
        public synchronized String report() { return result == null ? "" : result.report(); }
    }

    private CallNativeLogSummary() { }

    public static Result parseSnapshot(String saved) {
        if (saved == null || saved.isEmpty() || saved.length() > MAX_SNAPSHOT_CHARS) return null;
        try {
            String[] lines = saved.split("\n", -1);
            if (lines.length != Marker.values().length + 5 || !"RKC_NATIVE_V1".equals(lines[0])
                    || !"".equals(lines[lines.length - 1]) || !lines[3].matches("[01]{3}")) return null;
            Engine engine = Engine.valueOf(lines[1]);
            Status status = Status.valueOf(lines[2]);
            int[] counts = new int[Marker.values().length];
            for (int i = 0; i < counts.length; i++) {
                if (!lines[i + 4].matches("0|[1-9][0-9]{0,2}")) return null;
                counts[i] = Integer.parseInt(lines[i + 4]);
                if (counts[i] > MAX_COUNT) return null;
            }
            return new Result(engine, status, lines[3].charAt(0) == '1', lines[3].charAt(1) == '1',
                    lines[3].charAt(2) == '1', counts);
        } catch (IllegalArgumentException ignored) { return null; }
    }

    /** App-private, direct regular child only; rejects a linked voip_logs directory or log file. */
    public static Result read(File cacheDirectory, String path, Engine engine, PrivateFileAccess access) {
        if (cacheDirectory == null || path == null || path.isEmpty()) return empty(engine, Status.UNAVAILABLE);
        if (access == null) return empty(engine, Status.UNAVAILABLE);
        try {
            File cache = cacheDirectory.getCanonicalFile();
            File directory = new File(cache, "voip_logs");
            if (!directory.equals(directory.getCanonicalFile())) return empty(engine, Status.REJECTED);
            if (!directory.exists()) return empty(engine, Status.UNAVAILABLE);
            if (!access.isDirectoryNoFollow(directory)) return empty(engine, Status.REJECTED);
            File candidate = new File(path);
            if (!candidate.isAbsolute() || candidate.getParentFile() == null) return empty(engine, Status.REJECTED);
            File canonical = candidate.getCanonicalFile();
            if (!directory.equals(candidate.getParentFile().getCanonicalFile())
                    || !canonical.equals(new File(directory, candidate.getName()))) return empty(engine, Status.REJECTED);
            if (!candidate.exists()) return empty(engine, Status.UNAVAILABLE);
            if (!access.isRegularNoFollow(candidate)) return empty(engine, Status.REJECTED);
            try (InputStream stream = access.openRegularNoFollow(canonical)) {
                return parse(stream, engine);
            }
        } catch (IOException | SecurityException ignored) { return empty(engine, Status.IO_ERROR); }
    }

    /** Bounded byte parser. Overlong lines are discarded entirely, never interpreted partially. */
    public static Result parse(InputStream stream, Engine engine) {
        if (stream == null) return empty(engine, Status.UNAVAILABLE);
        int[] counts = new int[Marker.values().length];
        StringBuilder line = new StringBuilder(256);
        int bytes = 0, lines = 0;
        boolean byteLimit = false, lineLimit = false, longLineSkipped = false, discard = false;
        Status status;
        try {
            while (true) {
                if (bytes == MAX_BYTES) { byteLimit = true; break; }
                if (lines == MAX_LINES) { lineLimit = true; break; }
                int next = stream.read();
                if (next == -1) break;
                bytes++;
                if (next == '\n') {
                    if (!discard) observe(line.toString(), counts);
                    line.setLength(0); discard = false; lines++;
                } else if (!discard) {
                    if (line.length() == MAX_LINE_BYTES) {
                        discard = true; longLineSkipped = true; line.setLength(0);
                    } else if (next != '\r') {
                        line.append((char) next);
                    }
                }
            }
            // An incomplete bounded final line cannot prove a marker.
            if (!byteLimit && !lineLimit && !discard && line.length() != 0) observe(line.toString(), counts);
            status = bytes == 0 ? Status.EMPTY : byteLimit || lineLimit || longLineSkipped ? Status.PARTIAL : Status.READ;
        } catch (IOException | RuntimeException ignored) { status = Status.IO_ERROR; }
        return new Result(engine, status, byteLimit, lineLimit, longLineSkipped, counts);
    }

    private static Result empty(Engine engine, Status status) {
        return new Result(engine, status, false, false, false, new int[Marker.values().length]);
    }
    private static void add(int[] counts, Marker marker) {
        int index = marker.ordinal();
        if (counts[index] < MAX_COUNT) counts[index]++;
    }
    private static void observe(String line, int[] counts) {
        // Payload lines are interpreted only as a closed root @type observation. Never match
        // transport/error phrases embedded in JSON controlled by another participant.
        int incoming = line.indexOf("processSignalingData: ");
        int outgoing = line.indexOf("sendSignalingMessage: ");
        if (incoming >= 0 || outgoing >= 0) {
            int start = incoming >= 0 ? incoming + 22 : outgoing + 22;
            if (start >= line.length()) return;
            String payload = line.substring(start);
            boolean initial = rootType(payload, "InitialSetup");
            boolean candidates = rootType(payload, "Candidates");
            if (initial) add(counts, incoming >= 0 ? Marker.REMOTE_INITIAL_SETUP_LOG_OBSERVED : Marker.LOCAL_INITIAL_SETUP_LOG_OBSERVED);
            if (candidates) add(counts, incoming >= 0 ? Marker.REMOTE_CANDIDATES_LOG_OBSERVED : Marker.LOCAL_CANDIDATES_LOG_OBSERVED);
            return;
        }
        if (line.contains("SignalingSctpConnection: sent data of ")) add(counts, Marker.SCTP_SEND_OBSERVED);
        if (line.contains("SignalingSctpConnection: not ready to send,")
                || line.contains("SignalingSctpConnection: send error, storing data")) add(counts, Marker.SCTP_PENDING_OBSERVED);
        if (line.contains("receiveSignalingData: signalingConnection is not available")) add(counts, Marker.SIGNALING_CONNECTION_UNAVAILABLE);
        if (line.contains("receiveSignalingData could not decrypt signaling data")) add(counts, Marker.SIGNALING_DECRYPT_FAILED);
        if (line.contains("receiveSignalingData could not decompress gzipped data")) add(counts, Marker.SIGNALING_DECOMPRESS_FAILED);
        if (line.contains(": REFLECTOR ") && line.endsWith(" is now ready")) add(counts, Marker.REFLECTOR_READY_LOG_OBSERVED);
        if (line.contains(": DTLS setup complete.")) add(counts, Marker.DTLS_SETUP_LOG_OBSERVED);
        if (line.contains(": DTLS handshake complete.")) add(counts, Marker.DTLS_HANDSHAKE_LOG_OBSERVED);
        if (line.contains(": DTLS transport error, code=") || line.contains(": Couldn't start DTLS handshake")
                || line.contains(": Failed to handle DTLS packet.")) add(counts, Marker.DTLS_ERROR_LOG_OBSERVED);
        if (line.contains("Connected in ") && line.endsWith(" ms")) add(counts, Marker.NATIVE_CONNECTED_LOG_OBSERVED);
        if (line.contains("NativeNetworkingImpl timeout ")) add(counts, Marker.NATIVE_TIMEOUT_LOG_OBSERVED);
    }
    private static boolean rootType(String payload, String type) {
        return payload.startsWith("{\"@type\": \"" + type + "\"")
                || payload.startsWith("{\"@type\":\"" + type + "\"");
    }
}
