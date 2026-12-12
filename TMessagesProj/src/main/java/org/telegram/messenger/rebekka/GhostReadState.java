package org.telegram.messenger.rebekka;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Pure device-local consumption markers. It contains no network or account-slot policy. */
public final class GhostReadState {
    private static final int MAX_RECORDS = 8192;
    private static final int MAX_ENCODED = 2 * 1024 * 1024;
    private int readMax;
    private int mentionMax;
    private int mentionBeforeDate;
    private int reactionBeforeDate;
    private final Map<Integer, Integer> mentions = new HashMap<>();
    private final Map<Integer, Set<String>> reactionTokens = new HashMap<>();
    private int tokenCount;

    private static boolean validId(int id) {
        // The mark-all sentinel is not a watermark: consuming it would hide future messages.
        return id > 0 && id != Integer.MAX_VALUE;
    }

    public boolean markRead(int maxId) {
        if (!validId(maxId) || maxId <= readMax) return false;
        readMax = maxId;
        return true;
    }

    public boolean markMention(int id, int captureDate) {
        if (!validId(id) || captureDate <= 0 || captureDate == Integer.MAX_VALUE || mentions.size() >= MAX_RECORDS) return false;
        Integer previous = mentions.get(id);
        if (previous != null && previous >= captureDate) return false;
        mentions.put(id, captureDate);
        return true;
    }

    public boolean markAllMentions(int maxId, int captureDate) {
        if (!validId(maxId) || captureDate <= 0 || captureDate == Integer.MAX_VALUE
                || maxId < mentionMax || captureDate < mentionBeforeDate
                || maxId == mentionMax && captureDate == mentionBeforeDate) return false;
        mentionMax = maxId;
        mentionBeforeDate = captureDate;
        // Individual markers may carry a later capture date and must not be discarded.
        return true;
    }

    public boolean markReaction(int id, String token) {
        if (!validId(id) || !validToken(token)) return false;
        Set<String> tokens = reactionTokens.get(id);
        if (tokens != null && tokens.contains(token)) return false;
        // Fail open at a corruption/abuse bound; never evict an earlier consumed marker.
        if (tokenCount >= MAX_RECORDS) return false;
        if (tokens == null) reactionTokens.put(id, tokens = new HashSet<>());
        tokens.add(token);
        tokenCount++;
        return true;
    }

    public boolean markAllReactionsBefore(int beforeDateExclusive) {
        if (beforeDateExclusive <= reactionBeforeDate || beforeDateExclusive <= 0 || beforeDateExclusive == Integer.MAX_VALUE) return false;
        reactionBeforeDate = beforeDateExclusive;
        return true;
    }

    public int readMax() { return readMax; }

    public boolean isMessageRead(int id) {
        return validId(id) && id <= readMax;
    }

    public boolean isMentionRead(int id) {
        return isMentionRead(id, 0);
    }

    public boolean isMentionRead(int id, int editDate) {
        if (!validId(id)) return false;
        Integer captureDate = mentions.get(id);
        return id <= mentionMax && (editDate <= 0 || editDate < mentionBeforeDate)
                || captureDate != null && (editDate <= 0 || editDate < captureDate);
    }

    public boolean isReactionRead(int id, int date, String token) {
        if (!validId(id) || !validToken(token)) return false;
        Set<String> tokens = reactionTokens.get(id);
        return tokens != null && tokens.contains(token)
                || date > 0 && date < reactionBeforeDate;
    }

    public boolean hasState() {
        return readMax > 0 || mentionMax > 0 || reactionBeforeDate > 0
                || !mentions.isEmpty() || !reactionTokens.isEmpty();
    }

    /** A detached snapshot, copied before background encode/sort; never mutated after publication. */
    public GhostReadState copy() {
        GhostReadState result = new GhostReadState();
        result.readMax = readMax;
        result.mentionMax = mentionMax;
        result.mentionBeforeDate = mentionBeforeDate;
        result.reactionBeforeDate = reactionBeforeDate;
        result.mentions.putAll(mentions);
        for (Map.Entry<Integer, Set<String>> entry : reactionTokens.entrySet()) {
            result.reactionTokens.put(entry.getKey(), new HashSet<>(entry.getValue()));
        }
        result.tokenCount = tokenCount;
        return result;
    }

    private static boolean validToken(String token) {
        if (token == null || token.length() != 64) return false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'f')) return false;
        }
        return true;
    }

    /** Canonical, bounded, non-executable persistence. Tokens are SHA-256, not raw reaction data. */
    public String encode() {
        StringBuilder result = new StringBuilder();
        result.append("2,").append(readMax).append(',').append(mentionMax).append(',').append(mentionBeforeDate).append(',').append(reactionBeforeDate).append('\n');
        for (Map.Entry<Integer, Integer> entry : new TreeMap<>(mentions).entrySet()) {
            result.append("m,").append(entry.getKey()).append(',').append(entry.getValue()).append('\n');
        }
        for (Map.Entry<Integer, Set<String>> entry : new TreeMap<>(reactionTokens).entrySet()) {
            for (String token : new TreeSet<>(entry.getValue())) {
                result.append("r,").append(entry.getKey()).append(',').append(token).append('\n');
            }
        }
        if (result.length() > MAX_ENCODED) throw new IllegalStateException("Local read state bound exceeded");
        return result.toString();
    }

    /** Corrupt or oversized records fail open instead of hiding anything or throwing in the UI. */
    public static GhostReadState decode(String encoded) {
        GhostReadState empty = new GhostReadState();
        if (encoded == null || encoded.length() > MAX_ENCODED || encoded.length() == 0) return empty;
        try {
            String[] rows = encoded.split("\n", MAX_RECORDS * 2 + 2);
            if (rows.length == 0 || rows.length > MAX_RECORDS * 2 + 1) return empty;
            String[] header = rows[0].split(",", -1);
            if (header.length != 5 || !"2".equals(header[0])) return empty;
            int read = Integer.parseInt(header[1]);
            int mention = Integer.parseInt(header[2]);
            int mentionDate = Integer.parseInt(header[3]);
            int before = Integer.parseInt(header[4]);
            if (read < 0 || mention < 0 || mentionDate < 0 || before < 0 || read == Integer.MAX_VALUE
                    || mention == Integer.MAX_VALUE || mentionDate == Integer.MAX_VALUE || before == Integer.MAX_VALUE) return empty;
            GhostReadState state = new GhostReadState();
            state.readMax = read;
            state.mentionMax = mention;
            state.mentionBeforeDate = mentionDate;
            state.reactionBeforeDate = before;
            for (int i = 1; i < rows.length; i++) {
                if (rows[i].isEmpty()) continue;
                String[] columns = rows[i].split(",", -1);
                if (columns.length == 3 && "m".equals(columns[0])) {
                    int id = Integer.parseInt(columns[1]);
                    int captureDate = Integer.parseInt(columns[2]);
                    if (!validId(id) || captureDate <= 0 || captureDate == Integer.MAX_VALUE) return empty;
                    state.markMention(id, captureDate);
                } else if (columns.length == 3 && "r".equals(columns[0])) {
                    int id = Integer.parseInt(columns[1]);
                    if (!validId(id) || !validToken(columns[2])) return empty;
                    state.markReaction(id, columns[2]);
                } else return empty;
            }
            return state;
        } catch (RuntimeException malformed) {
            return empty;
        }
    }
}
