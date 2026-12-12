package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.rebekka.RebekkaPrivacyPolicy;
import org.telegram.messenger.rebekka.RebekkaHistoryExport;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Arrays;
import java.util.Comparator;

/**
 * Opt-in local history of ordinary, incoming text this installation actually received.
 * Does not recover server-deleted messages. No network/automatic export, media, secret/TTL content.
 */
public final class RebekkaHistory {
    public static final int MAX_ENTRIES = 500;
    public static final int MAX_FILE_BYTES = 512 * 1024;
    private static final int MAX_TEXT = 2048;
    private static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;
    private static final Object LOCK = new Object();
    private static final DispatchQueue QUEUE = new DispatchQueue("rebekka-local-history");
    private static final LinkedHashMap<String, Snapshot> snapshots = new LinkedHashMap<>();
    private static final ArrayList<Entry> entries = new ArrayList<>();
    private static boolean loaded;
    private static volatile boolean enabled;
    private static volatile boolean preferenceLoaded;
    private static volatile int options;
    private static final Runnable WRITE = RebekkaHistory::write;

    private RebekkaHistory() { }

    public static final class Entry {
        public final long timestamp;
        public final int account;
        public final long ownerId;
        public final long dialogId;
        public final int messageId;
        public final String event, origin;
        public final String before;
        public final String after;

        Entry(long timestamp, int account, long ownerId, long dialogId, int messageId,
              String event, String before, String after) {
            this(timestamp, account, ownerId, dialogId, messageId, event, before, after, "observed");
        }

        Entry(long timestamp, int account, long ownerId, long dialogId, int messageId,
              String event, String before, String after, String origin) {
            this.timestamp = timestamp;
            this.account = account;
            this.ownerId = ownerId;
            this.dialogId = dialogId;
            this.messageId = messageId;
            this.event = event;
            this.before = before;
            this.after = after;
            this.origin = origin;
        }
    }

    private static final class Snapshot {
        final int account;
        final long ownerId, dialogId, timestamp;
        final int messageId;
        final String text;
        final boolean channel, bot;

        Snapshot(int account, long ownerId, long dialogId, int messageId, String text, long timestamp, boolean channel, boolean bot) {
            this.account = account;
            this.ownerId = ownerId;
            this.dialogId = dialogId;
            this.messageId = messageId;
            this.text = text;
            this.timestamp = timestamp;
            this.channel = channel;
            this.bot = bot;
        }

        String key() { return account + ":" + ownerId + ":" + dialogId + ":" + messageId; }
    }

    private static SharedPreferences preferences() {
        Context context = ApplicationLoader.applicationContext;
        return context == null ? null : context.getSharedPreferences("rebekka_history", Context.MODE_PRIVATE);
    }

    public static boolean isEnabled() {
        if (!preferenceLoaded) synchronized (LOCK) {
            SharedPreferences prefs = preferences();
            if (prefs != null && !preferenceLoaded) {
                enabled = prefs.getBoolean("enabled", false);
                for (int bit = 1; bit <= 16; bit <<= 1) if (prefs.getBoolean(optionName(bit), false)) options |= bit;
                preferenceLoaded = true;
            }
        }
        return enabled;
    }

    public static void setEnabled(boolean value) {
        isEnabled();
        synchronized (LOCK) {
            enabled = value;
            preferenceLoaded = true;
            SharedPreferences prefs = preferences();
            if (prefs != null) prefs.edit().putBoolean("enabled", value).apply();
        }
    }

    private static String optionName(int bit) {
        switch (bit) {
            case 1: return "saveEdits";
            case 2: return "saveDeleted";
            case 4: return "saveBots";
            case 8: return "observeRead";
            case 16: return "observeOnline";
            default: throw new IllegalArgumentException("Unknown history option");
        }
    }
    private static boolean option(int bit) { isEnabled(); return (options & bit) != 0; }
    private static void option(int bit, boolean value) {
        isEnabled();
        synchronized (LOCK) {
            options = value ? options | bit : options & ~bit;
            SharedPreferences prefs = preferences();
            if (prefs != null) prefs.edit().putBoolean(optionName(bit), value).apply();
        }
    }
    public static boolean isSaveEditsEnabled() { return option(1); }
    public static void setSaveEditsEnabled(boolean value) { option(1, value); }
    public static boolean isSaveDeletedEnabled() { return option(2); }
    public static void setSaveDeletedEnabled(boolean value) { option(2, value); }
    public static boolean isSaveBotsEnabled() { return option(4); }
    public static void setSaveBotsEnabled(boolean value) { option(4, value); }
    public static boolean isObserveReadEnabled() { return option(8); }
    public static void setObserveReadEnabled(boolean value) { option(8, value); }
    public static boolean isObserveOnlineEnabled() { return option(16); }
    public static void setObserveOnlineEnabled(boolean value) { option(16, value); }

    private static boolean mayObservePerson(int account, long userId) {
        if (userId <= 0 || userId == UserConfig.getInstance(account).getClientUserId()) return false;
        TLRPC.User user = MessagesController.getInstance(account).getUser(userId);
        return RebekkaPrivacyPolicy.mayRecordPerson(user != null, user != null && user.bot, isSaveBotsEnabled());
    }

    /** Timestamp is local observation time, NOT the exact server/user read time. No text is fetched. */
    public static void observeRead(int account, long userId, int maxId) {
        if (isEnabled() && isObserveReadEnabled() && maxId > 0 && mayObservePerson(account, userId)) {
            observeMetadata(account, userId, maxId, "read_observed");
        }
    }
    /** Only called on an actual, unexpired userStatusOnline update. Never infers hidden timestamps. */
    public static void observeOnline(int account, long userId) {
        if (isEnabled() && isObserveOnlineEnabled() && mayObservePerson(account, userId)) {
            observeMetadata(account, userId, 0, "online_observed");
        }
    }
    private static void observeMetadata(int account, long userId, int messageId, String event) {
        final long owner = UserConfig.getInstance(account).getClientUserId(), now = System.currentTimeMillis();
        QUEUE.postRunnable(() -> {
            if (!isEnabled() || owner <= 0 || UserConfig.getInstance(account).getClientUserId() != owner
                    || !mayObservePerson(account, userId)
                    || ("read_observed".equals(event) ? !isObserveReadEnabled() : !isObserveOnlineEnabled())) return;
            synchronized (LOCK) {
                load();
                for (int i = entries.size() - 1; i >= 0; i--) {
                    Entry previous = entries.get(i);
                    if (previous.account == account && previous.ownerId == owner && previous.dialogId == userId
                            && "observed".equals(previous.origin) && event.equals(previous.event)) {
                        if ("read_observed".equals(event) ? previous.messageId >= messageId : now - previous.timestamp < 60000) return;
                        break;
                    }
                }
                entries.add(new Entry(now, account, owner, userId, messageId, event, "", ""));
                trim();
            }
            scheduleWrite();
        });
    }

    /** Snapshot primitives now: Telegram message objects are mutable and must not be queued. */
    public static void observeMessages(int account, List<TLRPC.Message> messages) {
        if (!isEnabled() || messages == null) return;
        final long ownerId = UserConfig.getInstance(account).getClientUserId();
        if (ownerId == 0) return;
        ArrayList<Snapshot> batch = new ArrayList<>();
        for (TLRPC.Message message : messages) {
            if (!(message instanceof TLRPC.TL_message) || message.peer_id == null) continue;
            long dialogId = MessageObject.getDialogId(message);
            TLRPC.User peerUser = DialogObject.isUserDialog(dialogId) ? MessagesController.getInstance(account).getUser(dialogId) : null;
            boolean bot = peerUser != null && peerUser.bot;
            if (DialogObject.isUserDialog(dialogId)
                    && !RebekkaPrivacyPolicy.mayRecordPerson(peerUser != null, bot, isSaveBotsEnabled())) continue;
            boolean expiring = message.ttl > 0 || message.ttl_period > 0 || message.expire_date > 0
                    || message.destroyTime != 0 || message.destroyTimeMillis != 0
                    || message.media != null && message.media.ttl_seconds != 0;
            boolean plainText = message instanceof TLRPC.TL_message && message.action == null
                    && (message.media == null || message.media instanceof TLRPC.TL_messageMediaEmpty);
            boolean ephemeral = MessageObject.isEphemeralAndNotWelcome(message);
            if (expiring || message.noforwards || ephemeral) {
                // An edit may turn a previously ordinary message into restricted content.
                batch.add(new Snapshot(account, ownerId, dialogId, message.id, null,
                        System.currentTimeMillis(), message.peer_id.channel_id != 0, bot));
                continue;
            }
            if (!RebekkaPrivacyPolicy.mayKeepText(!message.out, DialogObject.isEncryptedDialog(dialogId),
                    expiring, plainText, message.noforwards, MessageObject.isEphemeralAndNotWelcome(message),
                    message.id, message.message == null ? 0 : message.message.length())) continue;
            String text = message.message.length() > MAX_TEXT ? message.message.substring(0, MAX_TEXT) : message.message;
            batch.add(new Snapshot(account, ownerId, dialogId, message.id, text, System.currentTimeMillis(), message.peer_id.channel_id != 0, bot));
        }
        if (batch.isEmpty()) return;
        QUEUE.postRunnable(() -> {
            if (!isEnabled() || UserConfig.getInstance(account).getClientUserId() != ownerId) return;
            synchronized (LOCK) {
                load();
                for (Snapshot next : batch) {
                    if (next.bot && !isSaveBotsEnabled()) continue;
                    Snapshot previous = snapshots.remove(next.key());
                    if (next.text == null) {
                        entries.removeIf(entry -> entry.account == account && entry.ownerId == ownerId
                                && entry.dialogId == next.dialogId && entry.messageId == next.messageId);
                        continue;
                    }
                    snapshots.put(next.key(), next);
                    if (previous == null) {
                        entries.add(new Entry(next.timestamp, account, ownerId, next.dialogId,
                                next.messageId, "received", "", next.text));
                    } else if (!previous.text.equals(next.text)) {
                        if (isSaveEditsEnabled()) {
                            entries.add(new Entry(next.timestamp, account, ownerId, next.dialogId,
                                    next.messageId, "edited", previous.text, next.text));
                        } else {
                            removeTextEntries(account, ownerId, next.dialogId, next.messageId);
                            entries.add(new Entry(next.timestamp, account, ownerId, next.dialogId,
                                    next.messageId, "received", "", next.text));
                        }
                    }
                }
                trim();
            }
            scheduleWrite();
        });
    }

    /** dialogId=0 is Telegram's non-channel delete update: only matching cached ids are used. */
    public static void onDeleted(int account, long dialogId, List<Integer> messageIds) {
        if (!isEnabled() || messageIds == null || messageIds.isEmpty()) return;
        final long ownerId = UserConfig.getInstance(account).getClientUserId();
        final ArrayList<Integer> ids = new ArrayList<>(messageIds);
        QUEUE.postRunnable(() -> {
            if (!isEnabled() || ownerId == 0 || UserConfig.getInstance(account).getClientUserId() != ownerId) return;
            synchronized (LOCK) {
                load();
                Iterator<Snapshot> iterator = snapshots.values().iterator();
                while (iterator.hasNext()) {
                    Snapshot previous = iterator.next();
                    if (previous.account == account && previous.ownerId == ownerId
                            && (dialogId == 0 ? !previous.channel : previous.dialogId == dialogId)
                            && ids.contains(previous.messageId)) {
                        boolean personAllowed = !DialogObject.isUserDialog(previous.dialogId)
                                || mayObservePerson(account, previous.dialogId);
                        if (isSaveDeletedEnabled() && personAllowed && (!previous.bot || isSaveBotsEnabled())) {
                            entries.add(new Entry(System.currentTimeMillis(), account, ownerId, previous.dialogId,
                                    previous.messageId, "deleted", previous.text, ""));
                        } else {
                            removeTextEntries(account, ownerId, previous.dialogId, previous.messageId);
                        }
                        iterator.remove();
                    }
                }
                trim();
            }
            scheduleWrite();
        });
    }

    private static void removeTextEntries(int account, long owner, long dialog, int messageId) {
        entries.removeIf(entry -> entry.account == account && entry.ownerId == owner
                && entry.dialogId == dialog && entry.messageId == messageId && "observed".equals(entry.origin)
                && ("received".equals(entry.event) || "edited".equals(entry.event) || "deleted".equals(entry.event)));
    }

    public static List<Entry> getRecent(int limit) { return getRecent(UserConfig.selectedAccount, limit); }

    /** Current owner id prevents account-slot reuse from exposing a previous account's history. */
    public static List<Entry> getRecent(int account, int limit) {
        synchronized (LOCK) {
            load();
            if (trim()) scheduleWrite();
            long ownerId = UserConfig.getInstance(account).getClientUserId();
            ArrayList<Entry> result = new ArrayList<>();
            int max = Math.max(0, Math.min(MAX_ENTRIES, limit));
            for (int i = entries.size() - 1; i >= 0 && result.size() < max; i--) {
                Entry entry = entries.get(i);
                if (entry.account == account && entry.ownerId == ownerId && ownerId != 0) result.add(entry);
            }
            return result;
        }
    }

    /** Explicit export only: caller chooses a destination with SAF. Run on a background queue. */
    public static byte[] exportCurrentAccount(int account) {
        long ownerId = UserConfig.getInstance(account).getClientUserId();
        if (ownerId <= 0) throw new IllegalStateException("No active account");
        ArrayList<RebekkaHistoryExport.Record> records = new ArrayList<>();
        for (Entry entry : getRecent(account, MAX_ENTRIES)) {
            if (entry.ownerId != ownerId || DialogObject.isEncryptedDialog(entry.dialogId)
                    || DialogObject.isFolderDialogId(entry.dialogId)) continue;
            records.add(new RebekkaHistoryExport.Record(entry.timestamp, entry.dialogId, entry.messageId,
                    entry.event, entry.before, entry.after, entry.origin));
        }
        if (UserConfig.getInstance(account).getClientUserId() != ownerId) {
            throw new IllegalStateException("Account changed during export");
        }
        return RebekkaHistoryExport.encode(ownerId, records, System.currentTimeMillis());
    }

    public interface ExportCallback {
        /** UI-thread completion. Exactly one of data/error is non-null. */
        void onComplete(byte[] data, Exception error);
    }

    /** Queue-ordered export for SAF callers; no journal/file reads execute on the UI thread. */
    public static void exportCurrentAccountAsync(int account, ExportCallback callback) {
        if (callback == null) throw new IllegalArgumentException("Missing export callback");
        QUEUE.postRunnable(() -> {
            byte[] output = null;
            Exception failure = null;
            try { output = exportCurrentAccount(account); }
            catch (Exception error) { failure = error; }
            final byte[] result = output;
            final Exception error = failure;
            AndroidUtilities.runOnUIThread(() -> callback.onComplete(result, error));
        });
    }

    public interface ImportCallback { void onComplete(int importedCount, Exception error); }

    /** Explicit, same-owner, untrusted journal-only import. Never creates snapshots or Telegram messages. */
    public static void importCurrentAccountAsync(int account, byte[] data, ImportCallback callback) {
        if (callback == null || data == null || data.length > MAX_FILE_BYTES) throw new IllegalArgumentException("Invalid import request");
        final byte[] input = data.clone();
        final long owner = UserConfig.getInstance(account).getClientUserId();
        QUEUE.postRunnable(() -> {
            int imported = 0;
            Exception failure = null;
            try {
                List<RebekkaHistoryExport.Record> records = RebekkaHistoryExport.decode(input, owner, System.currentTimeMillis());
                if (UserConfig.getInstance(account).getClientUserId() != owner) throw new IllegalStateException("Account changed");
                synchronized (LOCK) {
                    load();
                    ArrayList<Entry> priorEntries = new ArrayList<>(entries);
                    LinkedHashMap<String, Snapshot> priorSnapshots = new LinkedHashMap<>(snapshots);
                    ArrayList<Entry> newlyImported = new ArrayList<>();
                    for (RebekkaHistoryExport.Record record : records) {
                        boolean duplicate = false;
                        for (Entry previous : entries) {
                            if (previous.account == account && previous.ownerId == owner && "imported".equals(previous.origin)
                                    && previous.timestamp == record.timestamp && previous.dialogId == record.dialogId
                                    && previous.messageId == record.messageId && previous.event.equals(record.event)
                                    && previous.before.equals(record.before) && previous.after.equals(record.after)) { duplicate = true; break; }
                        }
                        if (!duplicate) {
                            Entry next = new Entry(record.timestamp, account, owner, record.dialogId, record.messageId,
                                    record.event, record.before, record.after, "imported");
                            entries.add(next);
                            newlyImported.add(next);
                        }
                    }
                    entries.sort(Comparator.comparingLong(entry -> entry.timestamp));
                    trim();
                    QUEUE.cancelRunnable(WRITE);
                    if (!writeChecked()) {
                        entries.clear(); entries.addAll(priorEntries);
                        snapshots.clear(); snapshots.putAll(priorSnapshots);
                        throw new IllegalStateException("Could not save imported history");
                    }
                    for (Entry next : newlyImported) if (entries.contains(next)) imported++;
                }
            } catch (Exception error) { failure = error; }
            finally { Arrays.fill(input, (byte) 0); }
            final int result = imported;
            final Exception error = failure;
            AndroidUtilities.runOnUIThread(() -> callback.onComplete(result, error));
        });
    }

    /** Clear is ordered after already queued observations; later messages may be recorded if enabled. */
    public static void clear() {
        clear(null);
    }

    /** Optional completion runs on the UI thread only after the local clear has executed. */
    public static void clear(Runnable onCleared) {
        QUEUE.postRunnable(() -> {
            synchronized (LOCK) {
                snapshots.clear();
                entries.clear();
                loaded = true;
                AtomicFile file = file();
                if (file != null) file.delete();
            }
            QUEUE.cancelRunnable(WRITE);
            if (onCleared != null) AndroidUtilities.runOnUIThread(onCleared);
        });
    }

    private static AtomicFile file() {
        Context context = ApplicationLoader.applicationContext;
        // The upstream manifest enables Android backup; exclude this private journal explicitly.
        return context == null ? null : new AtomicFile(new File(context.getNoBackupFilesDir(), "rebekka-local-history.json"));
    }

    private static boolean trim() {
        int entryCount = entries.size(), snapshotCount = snapshots.size();
        long oldest = System.currentTimeMillis() - MAX_AGE_MS;
        entries.removeIf(entry -> entry.timestamp < oldest);
        snapshots.values().removeIf(snapshot -> snapshot.timestamp < oldest);
        while (entries.size() > MAX_ENTRIES) entries.remove(0);
        while (snapshots.size() > MAX_ENTRIES) snapshots.remove(snapshots.keySet().iterator().next());
        return entries.size() != entryCount || snapshots.size() != snapshotCount;
    }

    private static void load() {
        if (loaded) return;
        AtomicFile file = file();
        if (file == null) return;
        loaded = true;
        if (!file.getBaseFile().exists() || file.getBaseFile().length() > MAX_FILE_BYTES) return;
        try {
            JSONObject data = new JSONObject(new String(file.readFully(), StandardCharsets.UTF_8));
            JSONArray saved = data.optJSONArray("snapshots");
            if (saved != null) for (int i = 0; i < saved.length() && i < MAX_ENTRIES; i++) {
                JSONObject value = saved.getJSONObject(i);
                Snapshot snapshot = new Snapshot(value.getInt("a"), value.getLong("o"), value.getLong("d"),
                        value.getInt("m"), value.getString("text"), value.getLong("t"), value.optBoolean("channel", true), value.optBoolean("bot", false));
                snapshots.put(snapshot.key(), snapshot);
            }
            saved = data.optJSONArray("entries");
            if (saved != null) for (int i = 0; i < saved.length() && i < MAX_ENTRIES; i++) {
                JSONObject value = saved.getJSONObject(i);
                entries.add(new Entry(value.getLong("t"), value.getInt("a"), value.getLong("o"),
                        value.getLong("d"), value.getInt("m"), value.getString("event"),
                        value.getString("before"), value.getString("after"), value.optString("origin", "observed")));
            }
            if (trim()) scheduleWrite();
        } catch (Exception ignored) {
            // Never log private message content, even for malformed local files.
            snapshots.clear();
            entries.clear();
        }
    }

    private static byte[] serialize() throws Exception {
        JSONObject data = new JSONObject();
        JSONArray savedSnapshots = new JSONArray(), savedEntries = new JSONArray();
        for (Snapshot snapshot : snapshots.values()) {
            savedSnapshots.put(new JSONObject().put("a", snapshot.account).put("o", snapshot.ownerId)
                    .put("d", snapshot.dialogId).put("m", snapshot.messageId).put("t", snapshot.timestamp)
                    .put("channel", snapshot.channel).put("bot", snapshot.bot).put("text", snapshot.text));
        }
        for (Entry entry : entries) {
            savedEntries.put(new JSONObject().put("a", entry.account).put("o", entry.ownerId)
                    .put("d", entry.dialogId).put("m", entry.messageId).put("t", entry.timestamp)
                    .put("event", entry.event).put("origin", entry.origin).put("before", entry.before).put("after", entry.after));
        }
        data.put("version", 1).put("snapshots", savedSnapshots).put("entries", savedEntries);
        return data.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void scheduleWrite() {
        QUEUE.cancelRunnable(WRITE);
        QUEUE.postRunnable(WRITE, 1000);
    }

    private static void write() { writeChecked(); }

    private static boolean writeChecked() {
        synchronized (LOCK) {
            AtomicFile file = file();
            if (file == null) return false;
            FileOutputStream output = null;
            try {
                trim();
                byte[] bytes = serialize();
                while (bytes.length > MAX_FILE_BYTES && (!entries.isEmpty() || !snapshots.isEmpty())) {
                    if (!entries.isEmpty()) entries.remove(0);
                    if (!snapshots.isEmpty()) snapshots.remove(snapshots.keySet().iterator().next());
                    bytes = serialize();
                }
                output = file.startWrite();
                output.write(bytes);
                file.finishWrite(output);
                return true;
            } catch (Exception ignored) {
                if (output != null) file.failWrite(output);
                return false;
            }
        }
    }
}
