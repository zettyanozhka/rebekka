package org.telegram.messenger.voip;

import java.util.ArrayDeque;
import java.util.Arrays;

/** UI-thread-only, in-memory signaling retained while a contact call awaits access. */
final class PendingCallSignaling {
    static final int MAX_FRAMES = 64;
    static final int MAX_FRAME_BYTES = 128 * 1024;
    static final int MAX_TOTAL_BYTES = 512 * 1024;

    interface Receiver {
        void receive(byte[] frame);
    }

    private ArrayDeque<byte[]> frames = new ArrayDeque<>();
    private long callId;
    private long generation;
    private int bytes;
    private boolean armed;

    void arm(long id, long epoch) {
        clear();
        callId = id;
        generation = epoch;
        armed = true;
    }

    boolean matches(long id, long epoch) {
        return armed && callId == id && generation == epoch;
    }

    /** False means a matching call exceeded its bound; stale/empty input is ignored. */
    boolean offer(long id, long epoch, byte[] data) {
        if (!matches(id, epoch) || data == null || data.length == 0) return true;
        if (data.length > MAX_FRAME_BYTES || frames.size() >= MAX_FRAMES
                || data.length > MAX_TOTAL_BYTES - bytes) return false;
        frames.addLast(data.clone());
        bytes += data.length;
        return true;
    }

    void drain(long id, long epoch, Receiver receiver) {
        // An old completion must not clear a newer call's queue.
        if (!matches(id, epoch)) return;
        ArrayDeque<byte[]> pending = frames;
        frames = new ArrayDeque<>();
        armed = false;
        callId = generation = 0;
        bytes = 0;
        try {
            while (!pending.isEmpty()) {
                byte[] frame = pending.removeFirst();
                try {
                    // JNI synchronously copies this array into an owned native vector.
                    receiver.receive(frame);
                } finally {
                    Arrays.fill(frame, (byte) 0);
                }
            }
        } finally {
            wipe(pending);
        }
    }

    void clear() {
        wipe(frames);
        armed = false;
        callId = generation = 0;
        bytes = 0;
    }

    private static void wipe(ArrayDeque<byte[]> pending) {
        while (!pending.isEmpty()) Arrays.fill(pending.removeFirst(), (byte) 0);
    }
}
