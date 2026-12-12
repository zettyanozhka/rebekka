package org.telegram.messenger.rebekka;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Pure bounded JSON codec. Imports are always unverified journal records, never observations. */
public final class RebekkaHistoryExport {
    public static final int MAX_BYTES = 512 * 1024;
    public static final int MAX_ENTRIES = 500;
    public static final int MAX_TEXT = 2048;
    public static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;

    private RebekkaHistoryExport() { }

    public static final class Record {
        public final long timestamp, dialogId;
        public final int messageId;
        public final String event, before, after, origin;

        public Record(long timestamp, long dialogId, int messageId, String event, String before, String after) {
            this(timestamp, dialogId, messageId, event, before, after, "observed");
        }

        public Record(long timestamp, long dialogId, int messageId, String event, String before, String after, String origin) {
            this.timestamp = timestamp;
            this.dialogId = dialogId;
            this.messageId = messageId;
            this.event = event;
            this.before = before;
            this.after = after;
            this.origin = origin;
        }
    }

    /** Input order is newest-first. Omitted old records are never removed from the journal itself. */
    public static byte[] encode(long ownerId, List<Record> records, long now) {
        if (ownerId <= 0 || now <= 0 || records == null) throw new IllegalArgumentException("Invalid export context");
        JsonObject root = new JsonObject();
        root.addProperty("format", "rebekka-local-history");
        root.addProperty("version", 1);
        root.addProperty("ownerId", ownerId);
        root.addProperty("exportedAt", now);
        root.addProperty("order", "newest-first");
        JsonArray saved = new JsonArray();
        root.add("entries", saved);
        int bytesUsed = root.toString().getBytes(StandardCharsets.UTF_8).length;
        for (Record record : records) {
            if (saved.size() == MAX_ENTRIES) break;
            validate(record);
            if (record.timestamp < now - MAX_AGE_MS || record.timestamp > now + 5 * 60 * 1000L) continue;
            JsonObject item = new JsonObject();
            item.addProperty("timestamp", record.timestamp);
            item.addProperty("dialogId", record.dialogId);
            item.addProperty("messageId", record.messageId);
            item.addProperty("event", record.event);
            item.addProperty("before", record.before);
            item.addProperty("after", record.after);
            item.addProperty("origin", record.origin);
            int extra = item.toString().getBytes(StandardCharsets.UTF_8).length + (saved.size() == 0 ? 0 : 1);
            if (bytesUsed + extra > MAX_BYTES) break;
            bytesUsed += extra;
            saved.add(item);
        }
        byte[] result = root.toString().getBytes(StandardCharsets.UTF_8);
        if (result.length > MAX_BYTES) throw new IllegalStateException("Export limit exceeded");
        return result;
    }

    /** Untrusted files are same-owner only and always become labelled imported entries, never baselines. */
    public static List<Record> decode(byte[] bytes, long expectedOwner, long now) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES || expectedOwner <= 0 || now <= 0) {
            throw new IllegalArgumentException("Invalid import context");
        }
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            JsonReader reader = new JsonReader(new StringReader(text));
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            Set<String> seen = new HashSet<>();
            String format = null, order = null;
            long version = -1, owner = 0, exportedAt = 0;
            List<Record> records = null;
            while (reader.hasNext()) {
                String field = reader.nextName();
                if (!seen.add(field)) throw new IllegalArgumentException("Duplicate import field");
                switch (field) {
                    case "format": format = string(reader, 32); break;
                    case "version": version = integer(reader); break;
                    case "ownerId": owner = integer(reader); break;
                    case "exportedAt": exportedAt = integer(reader); break;
                    case "order": order = string(reader, 32); break;
                    case "entries":
                        records = new ArrayList<>();
                        reader.beginArray();
                        while (reader.hasNext()) {
                            if (records.size() == MAX_ENTRIES) throw new IllegalArgumentException("Too many import records");
                            records.add(readRecord(reader));
                        }
                        reader.endArray();
                        break;
                    default: throw new IllegalArgumentException("Unsupported import field");
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT || !"rebekka-local-history".equals(format)
                    || version != 1 || owner != expectedOwner || exportedAt <= 0 || exportedAt > now + 5 * 60 * 1000L
                    || !"newest-first".equals(order) || records == null) {
                throw new IllegalArgumentException("Invalid history file or account");
            }
            ArrayList<Record> accepted = new ArrayList<>();
            for (Record record : records) {
                validate(record);
                if (record.timestamp > now + 5 * 60 * 1000L) throw new IllegalArgumentException("Future history event");
                if (record.timestamp >= now - MAX_AGE_MS) accepted.add(record);
            }
            return accepted;
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (Exception error) {
            // Never include raw JSON, provider URI or message text in errors.
            throw new IllegalArgumentException("Invalid history JSON");
        }
    }

    private static Record readRecord(JsonReader reader) throws Exception {
        reader.beginObject();
        Set<String> seen = new HashSet<>();
        long timestamp = 0, dialog = 0, message = -1;
        String event = null, before = null, after = null;
        while (reader.hasNext()) {
            String field = reader.nextName();
            if (!seen.add(field)) throw new IllegalArgumentException("Duplicate record field");
            switch (field) {
                case "timestamp": timestamp = integer(reader); break;
                case "dialogId": dialog = integer(reader); break;
                case "messageId": message = integer(reader); break;
                case "event": event = string(reader, 32); break;
                case "before": before = string(reader, MAX_TEXT); break;
                case "after": after = string(reader, MAX_TEXT); break;
                case "origin":
                    String origin = string(reader, 16);
                    if (!"observed".equals(origin) && !"imported".equals(origin)) throw new IllegalArgumentException("Invalid origin");
                    break;
                default: throw new IllegalArgumentException("Unsupported record field");
            }
        }
        reader.endObject();
        if (message < 0 || message > Integer.MAX_VALUE) throw new IllegalArgumentException("Invalid message id");
        return new Record(timestamp, dialog, (int) message, event, before, after, "imported");
    }

    private static String string(JsonReader reader, int max) throws Exception {
        if (reader.peek() != JsonToken.STRING) throw new IllegalArgumentException("Expected a string");
        String value = reader.nextString();
        if (value.length() > max) throw new IllegalArgumentException("String limit exceeded");
        return value;
    }

    private static long integer(JsonReader reader) throws Exception {
        if (reader.peek() != JsonToken.NUMBER) throw new IllegalArgumentException("Expected an integer");
        String value = reader.nextString();
        if (!value.matches("-?(0|[1-9][0-9]{0,18})")) throw new IllegalArgumentException("Invalid integer");
        return Long.parseLong(value);
    }

    private static void validate(Record record) {
        if (record == null || record.dialogId == 0 || record.messageId < 0 || record.timestamp <= 0
                || record.before == null || record.after == null
                || record.before.length() > MAX_TEXT || record.after.length() > MAX_TEXT
                || (!"observed".equals(record.origin) && !"imported".equals(record.origin))) {
            throw new IllegalArgumentException("Invalid history record");
        }
        // Same encrypted/folder id namespaces used by upstream DialogObject.
        if (record.dialogId > 0 && (record.dialogId & 0x6000000000000000L) != 0) {
            throw new IllegalArgumentException("Only ordinary cloud dialogs can be exported");
        }
        boolean valid = record.messageId > 0 && ("received".equals(record.event) && record.before.isEmpty() && !record.after.isEmpty()
                || "edited".equals(record.event) && !record.before.isEmpty() && !record.after.isEmpty()
                || "deleted".equals(record.event) && !record.before.isEmpty() && record.after.isEmpty())
                || record.dialogId > 0 && record.before.isEmpty() && record.after.isEmpty()
                && ("read_observed".equals(record.event) && record.messageId > 0
                || "online_observed".equals(record.event) && record.messageId == 0);
        if (!valid) throw new IllegalArgumentException("Unsupported history event");
    }
}
