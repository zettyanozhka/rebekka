package org.telegram.messenger;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.telegram.messenger.rebekka.RebekkaDeletedPolicy;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

/** Private opt-in actual-message snapshots. No import/network; no writes to native message/dialog tables. */
public final class RebekkaDeletedMessages {
    private static final DispatchQueue QUEUE = new DispatchQueue("rebekka-deleted-messages");
    private static final HashMap<String, SQLiteDatabase> databases = new HashMap<>();
    private static final int PAGE_LIMIT = 200;
    private RebekkaDeletedMessages() { }
    public interface Callback { void onLoaded(ArrayList<MessageObject> messages); }
    private static android.content.SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("rebekka_deleted", Context.MODE_PRIVATE);
    }
    public static boolean isEnabled() { return preferences().getBoolean("enabled", false); }
    public static void setEnabled(boolean enabled) {
        preferences().edit().putBoolean("enabled", enabled).apply();
    }
    public static boolean isSaveBotsEnabled() { return preferences().getBoolean("saveBots", false); }
    public static void setSaveBotsEnabled(boolean enabled) { preferences().edit().putBoolean("saveBots", enabled).apply(); }
    public static int getRetention() {
        return RebekkaDeletedPolicy.normalizeRetention(preferences().getInt("retention", 0));
    }
    public static void setRetention(int value) {
        final int retention = RebekkaDeletedPolicy.normalizeRetention(value);
        preferences().edit().putInt("retention", retention).apply();
        QUEUE.postRunnable(() -> {
            for (int account : org.telegram.messenger.RebekkaAccountRegistry.iterationSlots()) {
                long owner = owner(account);
                if (owner <= 0) continue;
                try {
                    SQLiteDatabase db = existingDatabase(account, owner);
                    if (db != null) prune(db);
                } catch (Exception error) { report(error); }
            }
        });
    }
    public static boolean isRetained(MessageObject message) {
        return message != null && message.rebekkaDeleted && message.rebekkaDeletedOwner > 0
                && owner(message.currentAccount) == message.rebekkaDeletedOwner && !isExpired(message);
    }
    public static boolean isExpired(MessageObject message) {
        return message != null && message.rebekkaDeleted && RebekkaDeletedPolicy.expired(
                expires(message.rebekkaDeletedAt, getRetention()), System.currentTimeMillis());
    }
    private static long owner(int account) { return UserConfig.getInstance(account).getClientUserId(); }
    private static long expires(long timestamp, int retention) {
        return RebekkaDeletedPolicy.expiresAt(timestamp, retention, TimeZone.getDefault());
    }
    private static File directory() {
        File directory = new File(ApplicationLoader.applicationContext.getNoBackupFilesDir(), "rebekka-deleted");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IllegalStateException("Cannot create private deleted-message store");
        return directory;
    }
    private static SQLiteDatabase database(int account, long owner) {
        String key = account + "_" + owner;
        SQLiteDatabase db = databases.get(key);
        if (db == null) {
            db = SQLiteDatabase.openOrCreateDatabase(new File(directory(), key + ".sqlite"), null);
            db.execSQL("CREATE TABLE IF NOT EXISTS snapshots (uid INTEGER NOT NULL, mid INTEGER NOT NULL, date INTEGER NOT NULL, channel INTEGER NOT NULL, data BLOB NOT NULL, deleted_at INTEGER NOT NULL DEFAULT 0, expires_at INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(uid,mid))");
            db.execSQL("CREATE INDEX IF NOT EXISTS snapshot_deleted_page ON snapshots(uid,mid DESC) WHERE deleted_at > 0");
            db.execSQL("CREATE INDEX IF NOT EXISTS snapshot_expiry ON snapshots(expires_at)");
            db.execSQL("CREATE TABLE IF NOT EXISTS denied (uid INTEGER NOT NULL, mid INTEGER NOT NULL, PRIMARY KEY(uid,mid))");
            db.execSQL("CREATE TABLE IF NOT EXISTS cleared (uid INTEGER PRIMARY KEY, before_date INTEGER NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS cleared_senders (uid INTEGER NOT NULL, sender INTEGER NOT NULL, before_date INTEGER NOT NULL, PRIMARY KEY(uid,sender))");
            db.execSQL("CREATE TABLE IF NOT EXISTS peers (kind INTEGER NOT NULL, id INTEGER NOT NULL, data BLOB NOT NULL, PRIMARY KEY(kind,id))");
            db.execSQL("CREATE TABLE IF NOT EXISTS configuration (name TEXT PRIMARY KEY, value INTEGER NOT NULL)");
            databases.put(key, db);
        }
        return db;
    }
    private static SQLiteDatabase existingDatabase(int account, long owner) {
        String key = account + "_" + owner;
        SQLiteDatabase open = databases.get(key);
        if (open != null) return open;
        File file = new File(ApplicationLoader.applicationContext.getNoBackupFilesDir(), "rebekka-deleted/" + key + ".sqlite");
        return file.isFile() ? database(account, owner) : null;
    }
    private static void prune(SQLiteDatabase db) {
        int currentPolicy = getRetention(), storedPolicy = -1;
        try (Cursor cursor = db.rawQuery("SELECT value FROM configuration WHERE name = 'retention'", null)) {
            if (cursor.moveToFirst()) storedPolicy = cursor.getInt(0);
        }
        if (storedPolicy != currentPolicy) {
            // Re-evaluate before *any* expiry deletion. A queued read must not apply the old
            // one-week policy after the user has just selected Never.
            long after = 0;
            while (true) {
                ArrayList<long[]> page = new ArrayList<>();
                try (Cursor cursor = db.rawQuery("SELECT rowid, deleted_at FROM snapshots WHERE deleted_at > 0 AND rowid > ? ORDER BY rowid LIMIT 500", new String[]{"" + after})) {
                    while (cursor.moveToNext()) page.add(new long[]{cursor.getLong(0), cursor.getLong(1)});
                }
                if (page.isEmpty()) break;
                db.beginTransaction();
                try {
                    for (long[] row : page) {
                        db.execSQL("UPDATE snapshots SET expires_at = ? WHERE rowid = ?", new Object[]{expires(row[1], currentPolicy), row[0]});
                        after = row[0];
                    }
                    db.setTransactionSuccessful();
                } finally { db.endTransaction(); }
            }
            db.execSQL("INSERT OR REPLACE INTO configuration(name,value) VALUES('retention',?)", new Object[]{currentPolicy});
        }
        if (currentPolicy != getRetention()) { prune(db); return; }
        db.delete("snapshots", "expires_at > 0 AND expires_at <= ?", new String[]{"" + System.currentTimeMillis()});
    }
    private static void report(Exception error) {
        FileLog.e("Rebekka retained-message storage error: " + error.getClass().getSimpleName());
    }
    private static byte[] serialize(TLObject object) {
        if (object == null || object.getObjectSize() > 1024 * 1024) return null;
        SerializedData data = new SerializedData(object.getObjectSize());
        try { object.serializeToStream(data); return data.toByteArray(); }
        finally { data.cleanup(); }
    }
    private static boolean eligible(int account, TLRPC.Message message, Map<Long, TLRPC.User> users, Map<Long, TLRPC.Chat> chats, boolean restoring) {
        if (!(message instanceof TLRPC.TL_message) || message.peer_id == null || message.action != null) return false;
        long uid = MessageObject.getDialogId(message);
        MessagesController controller = MessagesController.getInstance(account);
        boolean known;
        boolean blocked;
        if (DialogObject.isUserDialog(uid)) {
            TLRPC.User user = users == null ? null : users.get(uid);
            if (user == null) user = controller.getUser(uid);
            known = user != null;
            blocked = controller.isUserNoForwards(uid) || !restoring && user != null && user.bot && !isSaveBotsEnabled();
        } else {
            TLRPC.Chat chat = chats == null ? null : chats.get(-uid);
            if (chat == null) chat = controller.getChat(-uid);
            known = chat != null;
            blocked = controller.isChatNoForwards(chat) || controller.isChatNoForwards(-uid);
        }
        boolean expiring = message.ttl != 0 || message.ttl_period != 0 || message.expire_date != 0
                || message.destroyTime != 0 || message.destroyTimeMillis != 0
                || message.media != null && message.media.ttl_seconds != 0;
        TLRPC.MessageMedia media = message.media;
        boolean allowedMedia = media == null || media instanceof TLRPC.TL_messageMediaEmpty
                || media instanceof TLRPC.TL_messageMediaPhoto || media instanceof TLRPC.TL_messageMediaDocument
                || media instanceof TLRPC.TL_messageMediaWebPage || media instanceof TLRPC.TL_messageMediaGeo
                || media instanceof TLRPC.TL_messageMediaContact;
        return known && RebekkaDeletedPolicy.mayKeep(true,
                !DialogObject.isEncryptedDialog(uid) && !DialogObject.isFolderDialogId(uid),
                blocked || message.noforwards, expiring, MessageObject.isEphemeral(message), allowedMedia,
                message.id, message.getObjectSize());
    }
    private static final class Snapshot {
        long uid, sender; int mid, date, channel; byte[] data;
        final ArrayList<Peer> peers = new ArrayList<>();
    }
    private static final class Peer {
        final int kind; final long id; final byte[] data;
        Peer(int kind, long id, byte[] data) { this.kind = kind; this.id = id; this.data = data; }
    }
    private static long clearableSender(TLRPC.Message message, long uid) {
        if (UserObject.isReplyUser(uid) && message.fwd_from != null && message.fwd_from.from_id != null)
            return MessageObject.getPeerId(message.fwd_from.from_id);
        return message.id == 1 ? 0 : MessageObject.getFromChatId(message);
    }
    private static void addPeer(Snapshot snapshot, int account, TLRPC.Peer peer, Map<Long, TLRPC.User> users, Map<Long, TLRPC.Chat> chats) {
        if (peer == null) return;
        MessagesController controller = MessagesController.getInstance(account);
        long id = peer.user_id != 0 ? peer.user_id : peer.channel_id != 0 ? peer.channel_id : peer.chat_id;
        TLObject object = peer.user_id != 0 ? users.get(id) : chats.get(id);
        if (object == null) object = peer.user_id != 0 ? controller.getUser(id) : controller.getChat(id);
        byte[] bytes = serialize(object);
        if (bytes != null) snapshot.peers.add(new Peer(peer.user_id != 0 ? 0 : 1,
                peer.user_id != 0 ? peer.user_id : peer.channel_id != 0 ? peer.channel_id : peer.chat_id, bytes));
    }
    /** Native receives only. Imported journal entries and display merges never call this. */
    public static void observeMessages(int account, List<TLRPC.Message> messages) {
        observeMessages(account, messages, null, null);
    }
    public static void observeMessages(int account, List<TLRPC.Message> messages, List<TLRPC.User> receivedUsers, List<TLRPC.Chat> receivedChats) {
        if (!isEnabled() || messages == null) return;
        final long capturedOwner = owner(account);
        if (capturedOwner <= 0) return;
        final HashMap<Long, TLRPC.User> users = new HashMap<>();
        final HashMap<Long, TLRPC.Chat> chats = new HashMap<>();
        if (receivedUsers != null) for (TLRPC.User user : receivedUsers) users.put(user.id, user);
        if (receivedChats != null) for (TLRPC.Chat chat : receivedChats) chats.put(chat.id, chat);
        final ArrayList<Snapshot> batch = new ArrayList<>();
        for (TLRPC.Message message : messages) {
            if (!(message instanceof TLRPC.TL_message) || message.id <= 0 || message.peer_id == null) continue;
            Snapshot snapshot = new Snapshot();
            snapshot.uid = MessageObject.getDialogId(message);
            snapshot.mid = message.id;
            snapshot.date = message.date;
            snapshot.channel = message.peer_id.channel_id == 0 ? 0 : 1;
            snapshot.sender = clearableSender(message, snapshot.uid);
            MessagesController controller = MessagesController.getInstance(account);
            boolean knownPeer = DialogObject.isUserDialog(snapshot.uid)
                    ? users.containsKey(snapshot.uid) || controller.getUser(snapshot.uid) != null
                    : chats.containsKey(-snapshot.uid) || controller.getChat(-snapshot.uid) != null;
            boolean explicitlyRestricted = message.noforwards || MessageObject.isEphemeral(message)
                    || message.ttl != 0 || message.ttl_period != 0 || message.expire_date != 0
                    || message.destroyTime != 0 || message.destroyTimeMillis != 0
                    || message.media != null && message.media.ttl_seconds != 0;
            // A native storage put may precede the UI's first user/chat cache update. It must not
            // invalidate the same batch's already serialized, known-peer snapshot merely for that.
            if (!knownPeer && !explicitlyRestricted) continue;
            if (eligible(account, message, users, chats, false)) {
                snapshot.data = serialize(message);
                addPeer(snapshot, account, message.peer_id, users, chats);
                addPeer(snapshot, account, message.from_id, users, chats);
                if (message.fwd_from != null) addPeer(snapshot, account, message.fwd_from.from_id, users, chats);
            }
            batch.add(snapshot);
        }
        if (batch.isEmpty()) return;
        QUEUE.postRunnable(() -> {
            if (!isEnabled() || owner(account) != capturedOwner) return;
            try {
                SQLiteDatabase db = database(account, capturedOwner);
                db.beginTransaction();
                try {
                    for (Snapshot next : batch) {
                        String[] key = {"" + next.uid, "" + next.mid};
                        if (next.data == null) { db.delete("snapshots", "uid = ? AND mid = ?", key); continue; }
                        boolean denied;
                        try (Cursor cursor = db.rawQuery("SELECT 1 FROM denied WHERE (uid = ? OR (uid = 0 AND ? = 0)) AND mid = ? UNION ALL SELECT 1 FROM cleared WHERE uid = ? AND before_date >= ? LIMIT 1",
                                new String[]{key[0], "" + next.channel, key[1], key[0], "" + next.date})) { denied = cursor.moveToFirst(); }
                        if (!denied && next.sender != 0) try (Cursor cursor = db.rawQuery("SELECT 1 FROM cleared_senders WHERE uid = ? AND sender = ? AND before_date >= ? LIMIT 1",
                                new String[]{key[0], "" + next.sender, "" + next.date})) { denied = cursor.moveToFirst(); }
                        if (denied) continue;
                        ContentValues values = new ContentValues();
                        values.put("uid", next.uid); values.put("mid", next.mid); values.put("date", next.date);
                        values.put("channel", next.channel); values.put("data", next.data);
                        long deletedAt = 0, expiration = 0;
                        try (Cursor cursor = db.rawQuery("SELECT deleted_at,expires_at FROM snapshots WHERE uid = ? AND mid = ?", key)) {
                            if (cursor.moveToFirst()) { deletedAt = cursor.getLong(0); expiration = cursor.getLong(1); }
                        }
                        values.put("deleted_at", deletedAt); values.put("expires_at", expiration);
                        db.insertWithOnConflict("snapshots", null, values, SQLiteDatabase.CONFLICT_REPLACE);
                        for (Peer peer : next.peers) {
                            ContentValues p = new ContentValues(); p.put("kind", peer.kind); p.put("id", peer.id); p.put("data", peer.data);
                            db.insertWithOnConflict("peers", null, p, SQLiteDatabase.CONFLICT_REPLACE);
                        }
                    }
                    db.setTransactionSuccessful();
                } finally { db.endTransaction(); }
                prune(db);
            } catch (Exception error) { report(error); }
        });
    }
    /** Genuine TL update only; uid=0 is Telegram's non-channel global message-id namespace. */
    public static void onServerDeleted(int account, long uid, List<Integer> ids) {
        if (!isEnabled() || ids == null || ids.isEmpty()) return;
        long capturedOwner = owner(account);
        ArrayList<Integer> copy = new ArrayList<>(ids);
        long deletedAt = System.currentTimeMillis();
        MessagesStorage.getInstance(account).getStorageQueue().postRunnable(() -> QUEUE.postRunnable(() -> {
            if (capturedOwner <= 0 || owner(account) != capturedOwner || !isEnabled()) return;
            try {
                SQLiteDatabase db = database(account, capturedOwner);
                db.beginTransaction();
                try {
                    for (Integer mid : copy) {
                        if (mid == null || mid <= 0) continue;
                        String scope = uid == 0 ? "channel = 0" : "uid = " + uid;
                        db.execSQL("UPDATE snapshots SET deleted_at = ?,expires_at = ? WHERE " + scope + " AND mid = ? AND deleted_at = 0",
                                new Object[]{deletedAt, expires(deletedAt, getRetention()), mid});
                    }
                    db.setTransactionSuccessful();
                } finally { db.endTransaction(); }
                prune(db);
            } catch (Exception error) { report(error); }
        }));
    }
    public static void forgetMessages(int account, long uid, List<Integer> ids) {
        if (ids == null || ids.isEmpty()) return;
        long capturedOwner = owner(account);
        ArrayList<Integer> copy = new ArrayList<>(ids);
        QUEUE.postRunnable(() -> {
            if (capturedOwner <= 0 || owner(account) != capturedOwner) return;
            try {
                SQLiteDatabase db = existingDatabase(account, capturedOwner);
                if (db == null && !isEnabled()) return;
                if (db == null) db = database(account, capturedOwner);
                db.beginTransaction();
                try {
                    for (Integer mid : copy) {
                        if (mid == null || mid <= 0) continue;
                        db.execSQL("INSERT OR IGNORE INTO denied(uid,mid) VALUES(?,?)", new Object[]{uid, mid});
                        db.delete("snapshots", (uid == 0 ? "channel = 0" : "uid = " + uid) + " AND mid = ?", new String[]{"" + mid});
                    }
                    db.setTransactionSuccessful();
                } finally { db.endTransaction(); }
            } catch (Exception error) { report(error); }
        });
    }
    public static void clearDialog(int account, long uid) {
        long capturedOwner = owner(account);
        long before = System.currentTimeMillis() / 1000L;
        QUEUE.postRunnable(() -> {
            if (capturedOwner <= 0 || owner(account) != capturedOwner) return;
            try {
                SQLiteDatabase db = existingDatabase(account, capturedOwner);
                if (db == null && !isEnabled()) return;
                if (db == null) db = database(account, capturedOwner);
                db.beginTransaction();
                try {
                    db.execSQL("INSERT OR IGNORE INTO denied(uid,mid) SELECT uid,mid FROM snapshots WHERE uid = ?", new Object[]{uid});
                    db.execSQL("INSERT OR REPLACE INTO cleared(uid,before_date) VALUES(?,?)", new Object[]{uid, before});
                    db.delete("snapshots", "uid = ?", new String[]{"" + uid});
                    db.setTransactionSuccessful();
                } finally { db.endTransaction(); }
            } catch (Exception error) { report(error); }
        });
    }
    /** Native local "delete all from sender"; retained rows are absent from the native table. */
    public static void clearSender(int account, long uid, long sender) {
        if (sender == 0) return;
        final long capturedOwner = owner(account), before = System.currentTimeMillis() / 1000L;
        QUEUE.postRunnable(() -> {
            if (capturedOwner <= 0 || owner(account) != capturedOwner) return;
            try {
                SQLiteDatabase db = existingDatabase(account, capturedOwner);
                if (db == null && !isEnabled()) return;
                if (db == null) db = database(account, capturedOwner);
                db.execSQL("INSERT OR REPLACE INTO cleared_senders(uid,sender,before_date) VALUES(?,?,?)", new Object[]{uid, sender, before});
                int after = Integer.MAX_VALUE;
                while (true) {
                    ArrayList<Integer> remove = new ArrayList<>();
                    int rows = 0;
                    try (Cursor cursor = db.rawQuery("SELECT mid,data FROM snapshots WHERE uid = ? AND mid < ? ORDER BY mid DESC LIMIT 200", new String[]{"" + uid, "" + after})) {
                        while (cursor.moveToNext()) {
                            rows++; after = cursor.getInt(0);
                            SerializedData data = null;
                            try {
                                data = new SerializedData(cursor.getBlob(1));
                                TLRPC.Message message = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                                if (message == null || clearableSender(message, uid) == sender) remove.add(after);
                            } catch (Exception error) { remove.add(after); report(error); }
                            finally { if (data != null) data.cleanup(); }
                        }
                    }
                    db.beginTransaction();
                    try {
                        for (Integer mid : remove) {
                            db.execSQL("INSERT OR IGNORE INTO denied(uid,mid) VALUES(?,?)", new Object[]{uid, mid});
                            db.delete("snapshots", "uid = ? AND mid = ?", new String[]{"" + uid, "" + mid});
                        }
                        db.setTransactionSuccessful();
                    } finally { db.endTransaction(); }
                    if (rows < 200) break;
                }
            } catch (Exception error) { report(error); }
        });
    }
    /** Also handles cleanup after UserConfig has already cleared its owner. */
    public static void clearAccount(int account) {
        QUEUE.postRunnable(() -> {
            String prefix = account + "_";
            for (String key : new ArrayList<>(databases.keySet())) if (key.startsWith(prefix)) databases.remove(key).close();
            try {
                File[] files = directory().listFiles();
                if (files != null) for (File file : files) if (file.getName().startsWith(prefix) && file.getName().endsWith(".sqlite")) SQLiteDatabase.deleteDatabase(file);
            } catch (Exception error) { report(error); }
        });
    }
    public static void clearRetainedAsync(int account, Runnable done) {
        long capturedOwner = owner(account);
        QUEUE.postRunnable(() -> {
            try {
                if (capturedOwner > 0 && owner(account) == capturedOwner) {
                    SQLiteDatabase db = existingDatabase(account, capturedOwner);
                    if (db != null) {
                        db.beginTransaction();
                        try {
                            db.execSQL("INSERT OR IGNORE INTO denied(uid,mid) SELECT uid,mid FROM snapshots");
                            db.delete("snapshots", null, null);
                            db.delete("peers", null, null);
                            db.setTransactionSuccessful();
                        } finally { db.endTransaction(); }
                    }
                }
            } catch (Exception error) { report(error); }
            if (done != null) AndroidUtilities.runOnUIThread(done);
        });
    }
    private static void addStoredPeer(SQLiteDatabase db, TLRPC.Peer peer, HashMap<Long, TLRPC.User> users, HashMap<Long, TLRPC.Chat> chats) {
        if (peer == null) return;
        int kind = peer.user_id != 0 ? 0 : 1;
        long id = kind == 0 ? peer.user_id : peer.channel_id != 0 ? peer.channel_id : peer.chat_id;
        try (Cursor cursor = db.rawQuery("SELECT data FROM peers WHERE kind = ? AND id = ?", new String[]{"" + kind, "" + id})) {
            if (cursor.moveToFirst()) {
                SerializedData data = new SerializedData(cursor.getBlob(0));
                try {
                    if (kind == 0) {
                        TLRPC.User user = TLRPC.User.TLdeserialize(data, data.readInt32(false), false);
                        if (user != null) users.put(user.id, user);
                    } else {
                        TLRPC.Chat chat = TLRPC.Chat.TLdeserialize(data, data.readInt32(false), false);
                        if (chat != null) chats.put(chat.id, chat);
                    }
                } finally { data.cleanup(); }
            }
        }
    }
    private static ArrayList<MessageObject> read(SQLiteDatabase db, int account, long capturedOwner, long uid,
                                                String clause, String[] arguments, int limit, boolean ascending) {
        ArrayList<MessageObject> result = new ArrayList<>();
        HashMap<Long, TLRPC.User> users = new HashMap<>();
        HashMap<Long, TLRPC.Chat> chats = new HashMap<>();
        prune(db);
        int remaining = Math.min(1000, Math.max(1, limit));
        Integer after = null;
        while (remaining > 0) {
            ArrayList<String> pageArgs = new ArrayList<>();
            Collections.addAll(pageArgs, arguments);
            String pageClause = clause;
            if (after != null) { pageClause += ascending ? " AND mid > ?" : " AND mid < ?"; pageArgs.add("" + after); }
            ArrayList<Integer> invalid = new ArrayList<>();
            int rows = 0;
            try (Cursor cursor = db.rawQuery("SELECT mid,data,deleted_at FROM snapshots WHERE uid = ? AND deleted_at > 0 " + pageClause + " ORDER BY mid " + (ascending ? "ASC" : "DESC") + " LIMIT " + remaining, pageArgs.toArray(new String[0]))) {
              while (cursor.moveToNext()) {
                rows++;
                int mid = cursor.getInt(0);
                after = mid;
                SerializedData data = null;
                try {
                    data = new SerializedData(cursor.getBlob(1));
                    TLRPC.Message message = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                    if (message == null || message.id != mid || MessageObject.getDialogId(message) != uid) { invalid.add(mid); continue; }
                    message.readAttachPath(data, capturedOwner);
                    message.dialog_id = uid;
                    addStoredPeer(db, message.peer_id, users, chats);
                    addStoredPeer(db, message.from_id, users, chats);
                    if (message.fwd_from != null) addStoredPeer(db, message.fwd_from.from_id, users, chats);
                    if (!eligible(account, message, users, chats, true)) { invalid.add(mid); continue; }
                    message.unread = false; message.media_unread = false;
                    message.mentioned = false; message.from_scheduled = false;
                    message.reply_markup = null; message.reactions = null;
                    MessageObject object = new MessageObject(account, message, users, chats, true, false);
                    object.rebekkaDeleted = true;
                    object.rebekkaDeletedAt = cursor.getLong(2);
                    object.rebekkaDeletedOwner = capturedOwner;
                    result.add(object);
                    remaining--;
                } catch (Exception error) { invalid.add(mid); report(error); }
                finally { if (data != null) data.cleanup(); }
              }
            }
            // Corrupt or newly restricted rows must neither block the next valid page nor keep
            // hasMoreDisplay true forever. Deleting after closing the cursor is SQLite-safe.
            for (Integer mid : invalid) db.delete("snapshots", "uid = ? AND mid = ?", new String[]{"" + uid, "" + mid});
            if (rows == 0 || invalid.isEmpty()) break;
        }
        // Native controller caches have UI-owned side effects (status/name maps). Restore known
        // peers there, never by calling putUser/putChat from the SQLite worker.
        AndroidUtilities.runOnUIThread(() -> {
            if (owner(account) != capturedOwner) return;
            MessagesController controller = MessagesController.getInstance(account);
            for (TLRPC.User user : users.values()) if (controller.getUser(user.id) == null) controller.putUser(user, true);
            for (TLRPC.Chat chat : chats.values()) if (controller.getChat(chat.id) == null) controller.putChat(chat, true);
        });
        return result;
    }
    /** Genuine deletion UI notification; ordered behind native storage and owner checked on UI delivery. */
    public static void loadDeletedAsync(int account, long uid, List<Integer> ids, Callback callback) {
        long capturedOwner = owner(account);
        ArrayList<Integer> copy = ids == null ? new ArrayList<>() : new ArrayList<>(ids);
        MessagesStorage.getInstance(account).getStorageQueue().postRunnable(() -> QUEUE.postRunnable(() -> {
            ArrayList<MessageObject> result = new ArrayList<>();
            if (capturedOwner > 0 && owner(account) == capturedOwner && !copy.isEmpty()) try {
                SQLiteDatabase db = existingDatabase(account, capturedOwner);
                if (db == null) {
                    AndroidUtilities.runOnUIThread(() -> { if (callback != null) callback.onLoaded(new ArrayList<>()); });
                    return;
                }
                for (int start = 0; start < copy.size(); start += PAGE_LIMIT) {
                    int end = Math.min(copy.size(), start + PAGE_LIMIT);
                    StringBuilder clause = new StringBuilder(" AND mid IN (");
                    ArrayList<String> args = new ArrayList<>(); args.add("" + uid);
                    for (int i = start; i < end; i++) { if (i > start) clause.append(','); clause.append('?'); args.add("" + copy.get(i)); }
                    clause.append(')');
                    result.addAll(read(db, account, capturedOwner, uid, clause.toString(), args.toArray(new String[0]), PAGE_LIMIT, false));
                    if (result.size() >= 1000) break;
                }
            } catch (Exception error) { report(error); }
            ArrayList<MessageObject> delivered = result;
            AndroidUtilities.runOnUIThread(() -> {
                if (callback != null) callback.onLoaded(owner(account) == capturedOwner ? delivered : new ArrayList<>());
            });
        }));
    }
    /** Display-only objects, after native message processing/persistence. */
    public static void mergeAsync(int account, long uid, int requestedCount, int maxId, int loadType,
                                  ArrayList<MessageObject> live, Runnable delivery) {
        mergeAsync(account, uid, requestedCount, maxId, loadType, live, new boolean[1], delivery);
    }
    public static void mergeAsync(int account, long uid, int requestedCount, int maxId, int loadType,
                                  ArrayList<MessageObject> live, boolean[] hasMoreDisplay, Runnable delivery) {
        long capturedOwner = owner(account);
        QUEUE.postRunnable(() -> {
            if (capturedOwner > 0 && owner(account) == capturedOwner) try {
                SQLiteDatabase db = existingDatabase(account, capturedOwner);
                if (db == null) { delivery.run(); return; }
                int lower = Integer.MAX_VALUE, upper = 0;
                for (MessageObject object : live) if (object.getId() > 0) { lower = Math.min(lower, object.getId()); upper = Math.max(upper, object.getId()); }
                ArrayList<String> args = new ArrayList<>(); args.add("" + uid);
                String clause;
                boolean backward = loadType == MessagesController.LOAD_BACKWARD
                        || loadType == MessagesController.LOAD_FROM_UNREAD && maxId <= 0;
                if (backward) {
                    clause = maxId > 0 ? " AND mid < ?" : "";
                    if (maxId > 0) args.add("" + maxId);
                    if (lower != Integer.MAX_VALUE && live.size() >= requestedCount) { clause += " AND mid >= ?"; args.add("" + lower); }
                } else if (loadType == MessagesController.LOAD_FORWARD) {
                    clause = " AND mid > ?"; args.add("" + maxId);
                    if (upper > 0) { clause += " AND mid <= ?"; args.add("" + upper); }
                } else {
                    clause = upper == 0 ? "" : " AND mid >= ? AND mid <= ?";
                    if (upper > 0) { args.add("" + lower); args.add("" + upper); }
                }
                ArrayList<MessageObject> retained;
                int anchor = maxId > 0 ? maxId : upper;
                if (loadType == MessagesController.LOAD_AROUND_DATE && maxId <= 0 && !live.isEmpty()) {
                    ArrayList<Integer> originalIds = new ArrayList<>();
                    for (MessageObject object : live) if (object.getId() > 0) originalIds.add(object.getId());
                    Collections.sort(originalIds, Collections.reverseOrder());
                    if (!originalIds.isEmpty()) anchor = originalIds.get(originalIds.size() / 2);
                }
                if (!backward && loadType != MessagesController.LOAD_FORWARD) {
                    ArrayList<String> before = new ArrayList<>(args); before.add("" + anchor);
                    ArrayList<String> after = new ArrayList<>(args); after.add("" + anchor);
                    retained = read(db, account, capturedOwner, uid, clause + " AND mid <= ?", before.toArray(new String[0]), requestedCount, false);
                    retained.addAll(read(db, account, capturedOwner, uid, clause + " AND mid > ?", after.toArray(new String[0]), requestedCount, true));
                } else retained = read(db, account, capturedOwner, uid, clause, args.toArray(new String[0]), requestedCount,
                        loadType == MessagesController.LOAD_FORWARD);
                if (owner(account) == capturedOwner && !retained.isEmpty()) {
                    ArrayList<MessageObject> special = new ArrayList<>();
                    ArrayList<Integer> specialPositions = new ArrayList<>();
                    HashMap<Integer, MessageObject> byId = new HashMap<>();
                    for (int i = 0; i < live.size(); i++) {
                        MessageObject object = live.get(i);
                        if (object.getId() <= 0) { special.add(object); specialPositions.add(i); }
                        else byId.put(object.getId(), object);
                    }
                    // A cache read racing the native delete can still contain the old row. The
                    // authenticated retained marker wins over that stale, unmarked UI object.
                    for (MessageObject object : retained) byId.put(object.getId(), object);
                    live.clear(); live.addAll(byId.values());
                    Collections.sort(live, (a, b) -> Integer.compare(b.getId(), a.getId()));
                    // The oldest DISPLAYED id is the next native page anchor. Do not keep a much
                    // older native row below a truncated retained range: it would skip retained ids.
                    if (requestedCount > 0) {
                        ArrayList<Integer> positive = new ArrayList<>();
                        for (MessageObject object : live) if (object.getId() > 0) positive.add(object.getId());
                        HashSet<Integer> kept = RebekkaDeletedPolicy.pageWindow(positive, requestedCount, anchor,
                                loadType == MessagesController.LOAD_FORWARD ? 1 : backward ? -1 : 0);
                        live.removeIf(object -> object.getId() > 0 && !kept.contains(object.getId()));
                    }
                    for (int i = 0; i < special.size(); i++) live.add(Math.min(specialPositions.get(i), live.size()), special.get(i));
                    HashMap<Integer, MessageObject> replies = new HashMap<>();
                    for (MessageObject object : live) replies.put(object.getId(), object);
                    for (MessageObject object : live) {
                        if (object.replyMessageObject != null || object.messageOwner.reply_to == null) continue;
                        TLRPC.MessageReplyHeader reply = object.messageOwner.reply_to;
                        if (reply.reply_to_peer_id != null && DialogObject.getPeerDialogId(reply.reply_to_peer_id) != uid) continue;
                        MessageObject target = replies.get(reply.reply_to_msg_id);
                        if (target != object && target != null) object.replyMessageObject = target;
                    }
                }
                int minimum = Integer.MAX_VALUE, maximum = 0;
                for (MessageObject object : live) if (object.getId() > 0) {
                    minimum = Math.min(minimum, object.getId()); maximum = Math.max(maximum, object.getId());
                }
                if (hasMoreDisplay != null && hasMoreDisplay.length > 0 && maximum > 0) {
                    // Trimming can also displace still-live native rows, not just retained rows.
                    // A native isEnd=true must not hide those displaced rows on the next page.
                    hasMoreDisplay[0] = loadType == MessagesController.LOAD_FORWARD ? upper > maximum : lower < minimum;
                    String direction = loadType == MessagesController.LOAD_FORWARD ? "mid > " + maximum : "mid < " + minimum;
                    try (Cursor more = db.rawQuery("SELECT 1 FROM snapshots WHERE uid = ? AND deleted_at > 0 AND " + direction + " LIMIT 1", new String[]{"" + uid})) {
                        hasMoreDisplay[0] |= more.moveToFirst();
                    }
                }
            } catch (Exception error) { report(error); }
            delivery.run();
        });
    }
}
