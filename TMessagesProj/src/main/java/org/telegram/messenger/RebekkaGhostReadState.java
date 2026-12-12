package org.telegram.messenger;

import android.content.SharedPreferences;

import org.telegram.messenger.rebekka.GhostReadState;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.ConnectionsManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Local view receipts, never Telegram read receipts. Account owners, not reusable slots, own them. */
public final class RebekkaGhostReadState {
    private static final Map<Long, OwnerState> owners = new HashMap<>();
    private static final Map<Integer, Long> retiredSlots = new HashMap<>();
    private static long nextRevision = 1;
    private static final ScheduledThreadPoolExecutor persistence = new ScheduledThreadPoolExecutor(1, runnable -> {
        Thread thread = new Thread(runnable, "RebekkaGhostReads");
        thread.setDaemon(true);
        return thread;
    });

    private static final class OwnerState {
        final SharedPreferences prefs;
        final Map<String, GhostReadState> scopes = new HashMap<>();
        final Set<String> persistedScopes = new HashSet<>();
        final Set<String> dirtyScopes = new HashSet<>();
        long revision = nextRevision++;
        long session = nextRevision++;
        boolean writeScheduled;
        boolean ignorePersisted;

        OwnerState(long owner) {
            prefs = ApplicationLoader.applicationContext.getSharedPreferences("rebekka_ghost_reads_v1_" + owner, 0);
        }
    }

    private RebekkaGhostReadState() { }

    public static synchronized long owner(int account) {
        UserConfig config = UserConfig.getInstance(account);
        long owner = config.isClientActivated() ? config.getClientUserId() : 0;
        Long retiredOwner = retiredSlots.get(account);
        return retiredOwner != null && retiredOwner == owner ? 0 : owner;
    }

    private static OwnerState state(long owner) {
        if (owner <= 0 || ApplicationLoader.applicationContext == null) return null;
        OwnerState state = owners.get(owner);
        if (state == null) owners.put(owner, state = new OwnerState(owner));
        return state;
    }

    private static String key(long did, long topic) { return "s_" + did + "_" + topic; }

    private static GhostReadState scope(OwnerState owner, long did, long topic) {
        if (owner == null || did == 0) return null;
        String key = key(did, topic);
        GhostReadState state = owner.scopes.get(key);
        if (state == null) {
            String encoded;
            try { encoded = owner.ignorePersisted ? "" : owner.prefs.getString(key, ""); }
            catch (ClassCastException corrupt) { encoded = ""; }
            owner.scopes.put(key, state = GhostReadState.decode(encoded));
        }
        return state;
    }

    private static void changed(OwnerState owner, long did, long topic, GhostReadState scope) {
        if (owner == null || scope == null) return;
        String key = key(did, topic);
        owner.persistedScopes.add(key);
        owner.dirtyScopes.add(key);
        owner.revision = nextRevision++;
        if (!owner.writeScheduled) {
            owner.writeScheduled = true;
            final long session = owner.session;
            persistence.schedule(() -> drain(owner, session), 20, TimeUnit.MILLISECONDS);
        }
    }

    private static void drain(OwnerState owner, long expectedSession) {
        Map<String, GhostReadState> snapshots = new HashMap<>();
        synchronized (RebekkaGhostReadState.class) {
            if (owner.session != expectedSession) return;
            for (String key : owner.dirtyScopes) {
                GhostReadState scope = owner.scopes.get(key);
                if (scope != null) snapshots.put(key, scope.copy());
            }
            owner.dirtyScopes.clear();
            owner.writeScheduled = false;
        }
        // Sorting, encoding and disk IO are outside the lock used by chat/UI readers.
        if (!snapshots.isEmpty()) {
            try {
                SharedPreferences.Editor editor = owner.prefs.edit();
                for (Map.Entry<String, GhostReadState> entry : snapshots.entrySet()) {
                    editor.putString(entry.getKey(), entry.getValue().encode());
                    int split = entry.getKey().indexOf('_', 2);
                    if (split > 2) editor.putString("d_" + entry.getKey().substring(2, split), "1");
                }
                synchronized (RebekkaGhostReadState.class) {
                    if (owner.session != expectedSession) return;
                }
                // One serial executor also orders logout clears before a new owner's writes.
                if (!editor.commit()) throw new IllegalStateException("Local read persistence failed");
            } catch (RuntimeException failedWrite) {
                synchronized (RebekkaGhostReadState.class) {
                    if (owner.session == expectedSession) owner.dirtyScopes.addAll(snapshots.keySet());
                }
                // Retain dirty markers for next mark/flush; a flush Future reports this failure.
                throw failedWrite;
            }
        }
    }

    /** A non-blocking lifecycle/test flush. Await the returned Future only off the Android main thread. */
    public static synchronized Future<?> flushAsync(int account) {
        OwnerState state = state(owner(account));
        if (state == null) return persistence.submit(() -> { });
        final long session = state.session;
        return persistence.submit(() -> drain(state, session));
    }

    private static boolean capture(int account, long did) {
        return did != 0 && owner(account) > 0 && RebekkaPrivacy.shouldHideRead(did, false);
    }

    private static boolean capture(int account, long expectedOwner, long did) {
        return expectedOwner > 0 && owner(account) == expectedOwner && capture(account, did);
    }

    public static synchronized long session(int account) {
        OwnerState state = state(owner(account));
        return state == null ? 0 : state.session;
    }

    public static synchronized boolean isSessionCurrent(int account, long expectedOwner, long expectedSession) {
        return expectedOwner > 0 && expectedSession > 0 && owner(account) == expectedOwner
                && session(account) == expectedSession;
    }

    public static synchronized long revision(int account, long did, long topic) {
        OwnerState state = state(owner(account));
        return state == null ? 0 : state.revision;
    }

    public static synchronized boolean isCurrent(int account, long expectedOwner, long revision, long did, long topic) {
        return expectedOwner > 0 && owner(account) == expectedOwner
                && revision > 0 && revision(account, did, topic) == revision;
    }

    public static synchronized void markRead(int account, long did, long topic, int maxId) {
        markRead(account, owner(account), did, topic, maxId);
    }

    public static synchronized void markRead(int account, long expectedOwner, long did, long topic, int maxId) {
        if (!capture(account, expectedOwner, did)) return;
        OwnerState owner = state(owner(account));
        GhostReadState scope = scope(owner, did, topic);
        if (scope != null && scope.markRead(maxId)) changed(owner, did, topic, scope);
    }

    public static synchronized void markRead(int account, long expectedOwner, long expectedSession, long did, long topic, int maxId) {
        if (isSessionCurrent(account, expectedOwner, expectedSession)) markRead(account, expectedOwner, did, topic, maxId);
    }

    public static synchronized void markMention(int account, long did, long topic, int mid) {
        markMention(account, owner(account), did, topic, mid);
    }

    public static synchronized void markMention(int account, long expectedOwner, long did, long topic, int mid) {
        if (!capture(account, expectedOwner, did)) return;
        markMentionAt(account, expectedOwner, did, topic, mid, ConnectionsManager.getInstance(account).getCurrentTime());
    }

    public static synchronized void markMention(int account, long expectedOwner, long expectedSession, long did, long topic, int mid) {
        if (isSessionCurrent(account, expectedOwner, expectedSession)) markMention(account, expectedOwner, did, topic, mid);
    }

    /** Clock-explicit variant for already-captured server time and isolated no-network fixtures. */
    public static synchronized void markMentionAt(int account, long expectedOwner, long did, long topic, int mid, int captureDate) {
        if (!capture(account, expectedOwner, did)) return;
        OwnerState owner = state(owner(account));
        GhostReadState scope = scope(owner, did, topic);
        if (scope != null && scope.markMention(mid, captureDate)) changed(owner, did, topic, scope);
    }

    public static synchronized void markAllMentions(int account, long did, long topic, int maxKnownId) {
        if (!capture(account, did)) return;
        markAllMentionsAt(account, owner(account), did, topic, maxKnownId, ConnectionsManager.getInstance(account).getCurrentTime());
    }

    public static synchronized void markAllMentionsAt(int account, long expectedOwner, long did, long topic, int maxKnownId, int captureDate) {
        if (!capture(account, expectedOwner, did)) return;
        OwnerState owner = state(owner(account));
        GhostReadState scope = scope(owner, did, topic);
        if (scope != null && scope.markAllMentions(maxKnownId, captureDate)) changed(owner, did, topic, scope);
    }

    public static synchronized void markSeen(int account, long did, long topic, int mid, TLRPC.TL_messageReactions reactions) {
        markSeen(account, owner(account), did, topic, mid, reactions);
    }

    public static synchronized void markSeen(int account, long expectedOwner, long did, long topic, int mid, TLRPC.TL_messageReactions reactions) {
        if (!capture(account, expectedOwner, did) || reactions == null || reactions.recent_reactions == null) return;
        OwnerState owner = state(owner(account));
        GhostReadState scope = scope(owner, did, topic);
        boolean changed = false;
        if (scope != null) for (TLRPC.MessagePeerReaction reaction : reactions.recent_reactions) {
            // Capture before callers clear unread. Already-read entries are not new consumption.
            if (reaction != null && reaction.unread) changed |= scope.markReaction(mid, token(reaction));
        }
        if (changed) changed(owner, did, topic, scope);
    }

    public static synchronized void markSeen(int account, long expectedOwner, long expectedSession, long did, long topic, int mid, TLRPC.TL_messageReactions reactions) {
        if (isSessionCurrent(account, expectedOwner, expectedSession)) markSeen(account, expectedOwner, did, topic, mid, reactions);
    }

    public static synchronized void markAllReactions(int account, long did, long topic, int beforeDateExclusive) {
        markAllReactions(account, owner(account), did, topic, beforeDateExclusive);
    }

    public static synchronized void markAllReactions(int account, long expectedOwner, long did, long topic, int beforeDateExclusive) {
        if (!capture(account, expectedOwner, did)) return;
        OwnerState owner = state(owner(account));
        GhostReadState scope = scope(owner, did, topic);
        if (scope != null && scope.markAllReactionsBefore(beforeDateExclusive)) changed(owner, did, topic, scope);
    }

    public static synchronized int localReadMax(int account, long did, long topic) {
        OwnerState owner = state(owner(account));
        GhostReadState local = scope(owner, did, topic);
        GhostReadState whole = topic == 0 ? null : scope(owner, did, 0);
        return Math.max(local == null ? 0 : local.readMax(), whole == null ? 0 : whole.readMax());
    }

    public static synchronized boolean isMentionLocallyRead(int account, long did, long topic, int mid) {
        return isMentionLocallyRead(account, did, topic, mid, 0);
    }

    public static synchronized boolean isMentionLocallyRead(int account, long did, long topic, int mid, int editDate) {
        OwnerState owner = state(owner(account));
        GhostReadState local = scope(owner, did, topic);
        GhostReadState whole = topic == 0 ? null : scope(owner, did, 0);
        return local != null && local.isMentionRead(mid, editDate) || whole != null && whole.isMentionRead(mid, editDate);
    }

    public static synchronized boolean hasState(int account, long did, long topic) {
        OwnerState owner = state(owner(account));
        if (owner == null || did == 0) return false;
        GhostReadState local = scope(owner, did, topic);
        GhostReadState whole = topic == 0 ? null : scope(owner, did, 0);
        if (local != null && local.hasState() || whole != null && whole.hasState()) return true;
        // A dialog aggregate includes its locally-read topics, not only scope zero.
        if (topic == 0) {
            String prefix = "s_" + did + "_";
            for (String key : owner.persistedScopes) if (key.startsWith(prefix)) return true;
            if (!owner.ignorePersisted) {
                try { if ("1".equals(owner.prefs.getString("d_" + did, ""))) return true; }
                catch (ClassCastException corrupt) { /* Invalid index cannot suppress a message. */ }
            }
        }
        return false;
    }

    public static synchronized boolean applyToMessage(int account, TLRPC.Message message, long topic) {
        return applyToMessage(account, owner(account), message, topic);
    }

    public static synchronized boolean applyToMessage(int account, long expectedOwner, TLRPC.Message message, long topic) {
        if (message == null || message.id <= 0) return false;
        long did = MessageObject.getDialogId(message);
        if (did == 0 || expectedOwner <= 0 || owner(account) != expectedOwner) return false;
        boolean changed = false;
        if (!message.out && message.unread && message.id <= localReadMax(account, did, topic)) {
            message.unread = false;
            changed = true;
        }
        // Content-read is independent: a normal local read must not consume a voice/media item.
        if (message.mentioned && message.media_unread && isMentionLocallyRead(account, did, topic, message.id, message.edit_date)) {
            message.media_unread = false;
            changed = true;
        }
        return applyToReactions(account, did, topic, message.id, message.reactions) || changed;
    }

    public static synchronized boolean applyToMessage(int account, long expectedOwner, long expectedSession, TLRPC.Message message, long topic) {
        return isSessionCurrent(account, expectedOwner, expectedSession) && applyToMessage(account, expectedOwner, message, topic);
    }

    public static synchronized boolean applyToReactions(int account, long did, long topic, int mid, TLRPC.TL_messageReactions reactions) {
        if (reactions == null || reactions.recent_reactions == null || owner(account) <= 0) return false;
        OwnerState owner = state(owner(account));
        GhostReadState local = scope(owner, did, topic);
        GhostReadState whole = topic == 0 ? null : scope(owner, did, 0);
        boolean changed = false;
        for (TLRPC.MessagePeerReaction reaction : reactions.recent_reactions) {
            if (reaction == null || !reaction.unread) continue;
            String token = token(reaction);
            if (local != null && local.isReactionRead(mid, reaction.date, token)
                    || whole != null && whole.isReactionRead(mid, reaction.date, token)) {
                reaction.unread = false;
                changed = true;
            }
        }
        return changed;
    }

    private static String token(TLRPC.MessagePeerReaction reaction) {
        // Legacy payloads without a server date have no reliable reaction revision. Fail open.
        if (reaction == null || reaction.date <= 0 || reaction.peer_id == null || reaction.reaction == null) return null;
        String peer;
        if (reaction.peer_id.user_id != 0) peer = "u" + reaction.peer_id.user_id;
        else if (reaction.peer_id.chat_id != 0) peer = "g" + reaction.peer_id.chat_id;
        else if (reaction.peer_id.channel_id != 0) peer = "c" + reaction.peer_id.channel_id;
        else return null;
        String value;
        if (reaction.reaction instanceof TLRPC.TL_reactionEmoji) {
            String emoji = ((TLRPC.TL_reactionEmoji) reaction.reaction).emoticon;
            if (emoji == null || emoji.isEmpty() || emoji.length() > 128) return null;
            value = "e" + emoji.length() + ":" + emoji;
        } else if (reaction.reaction instanceof TLRPC.TL_reactionCustomEmoji) {
            value = "x" + ((TLRPC.TL_reactionCustomEmoji) reaction.reaction).document_id;
        } else if (reaction.reaction instanceof TLRPC.TL_reactionPaid) value = "p";
        else return null;
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest((peer + "|" + reaction.date + "|" + value).getBytes(StandardCharsets.UTF_8));
            char[] hex = new char[bytes.length * 2];
            final char[] alphabet = "0123456789abcdef".toCharArray();
            for (int i = 0; i < bytes.length; i++) {
                hex[i * 2] = alphabet[(bytes[i] & 255) >>> 4];
                hex[i * 2 + 1] = alphabet[bytes[i] & 15];
            }
            return new String(hex);
        } catch (NoSuchAlgorithmException unavailable) { return null; }
    }

    /** Called before UserConfig clears clientUserId. In-flight callbacks retain an invalid revision. */
    public static synchronized void clearAccount(int account, long expectedOwner) {
        if (expectedOwner <= 0 || owner(account) != expectedOwner) return;
        OwnerState state = state(expectedOwner);
        if (state != null) {
            state.prefs.edit().clear().apply();
            state.scopes.clear();
            state.persistedScopes.clear();
            state.dirtyScopes.clear();
            state.ignorePersisted = true;
            state.revision = nextRevision++;
            state.session = nextRevision++;
            state.writeScheduled = false;
            persistence.execute(() -> state.prefs.edit().clear().commit());
        }
        // clearConfig has not yet reset currentUser; close this brief asynchronous capture window.
        retiredSlots.put(account, expectedOwner);
    }

    /** Reopens a retired slot only after a new authenticated owner was installed in UserConfig. */
    public static synchronized void activateAccount(int account, long expectedOwner) {
        if (expectedOwner <= 0 || UserConfig.getInstance(account).getClientUserId() != expectedOwner) return;
        if (retiredSlots.remove(account) != null) {
            OwnerState state = state(expectedOwner);
            if (state != null) {
                state.revision = nextRevision++;
                state.session = nextRevision++;
            }
        }
    }
}
