package org.telegram.messenger.rebekka;

import java.util.Arrays;
import java.util.TreeSet;

/** Persisted sparse slot IDs. Slots are never renumbered or recycled in-process. */
public final class AccountSlotRegistry {
    public interface Persistence { boolean save(int[] slots, int next); }
    private final TreeSet<Integer> slots = new TreeSet<>();
    private final Persistence persistence;
    private int next;

    public AccountSlotRegistry(int[] restored, int next, Persistence persistence) {
        if (restored == null || persistence == null) throw new IllegalArgumentException("registry");
        for (int slot : restored) {
            if (slot < 0 || slot == Integer.MAX_VALUE || !slots.add(slot))
                throw new IllegalArgumentException("invalid account slot registry");
        }
        if (slots.isEmpty() || next <= slots.last() || next < 0)
            throw new IllegalArgumentException("invalid next account slot");
        this.next = next;
        this.persistence = persistence;
    }

    /** Commit before exposing a slot to controllers or starting authentication. */
    public synchronized int allocate() {
        if (next == Integer.MAX_VALUE) throw new IllegalStateException("account slot IDs exhausted");
        int slot = next;
        int[] candidate = Arrays.copyOf(snapshot(), slots.size() + 1);
        candidate[candidate.length - 1] = slot;
        if (!persistence.save(candidate, slot + 1))
            throw new IllegalStateException("cannot persist account slot");
        slots.add(slot);
        next++;
        return slot;
    }

    public synchronized boolean contains(int slot) { return slots.contains(slot); }
    public synchronized int[] snapshot() {
        int[] result = new int[slots.size()];
        int i = 0;
        for (int slot : slots) result[i++] = slot;
        return result;
    }
}
