package org.telegram.messenger.rebekka;

import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** Lazy per-slot state. A sparse slot ID never becomes an array allocation size. */
public final class AccountSlotMap<T> {
    private final ConcurrentHashMap<Integer, T> values = new ConcurrentHashMap<>();
    private final Supplier<T> defaultFactory;

    public AccountSlotMap() { this(null); }
    public AccountSlotMap(Supplier<T> defaultFactory) { this.defaultFactory = defaultFactory; }

    public T get(int slot) {
        if (slot < 0) throw new IllegalArgumentException("negative account slot");
        T existing = values.get(slot);
        return existing != null || defaultFactory == null ? existing
                : values.computeIfAbsent(slot, ignored -> defaultFactory.get());
    }

    public T set(int slot, T value) {
        if (slot < 0) throw new IllegalArgumentException("negative account slot");
        if (value == null) values.remove(slot); else values.put(slot, value);
        return value;
    }

    public int size() { return values.size(); }
    public int[] keys() {
        ArrayList<Integer> keys = new ArrayList<>(values.keySet());
        Collections.sort(keys);
        int[] result = new int[keys.size()];
        for (int i = 0; i < result.length; i++) result[i] = keys.get(i);
        return result;
    }
}
