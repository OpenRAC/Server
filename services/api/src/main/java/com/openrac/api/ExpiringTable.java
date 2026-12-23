package com.openrac.api;

import java.util.LinkedHashMap;

/** Fixed lifetimes keep insertion order identical to expiry order. Callers serialize updates. */

final class ExpiringTable<T> {
    private final LinkedHashMap<String, Entry<T>> entries = new LinkedHashMap<>();
    private final int capacity;
    private final long lifetime;

    ExpiringTable(int capacity, long lifetime) {
        this.capacity = capacity;
        this.lifetime = lifetime;
    }

    T get(String key, long now) {
        expire(now);
        Entry<T> entry = entries.get(key);
        return entry == null ? null : entry.value;
    }

    T remove(String key, long now) {
        expire(now);
        Entry<T> entry = entries.remove(key);
        return entry == null ? null : entry.value;
    }

    long put(String key, T value, long now) {
        expire(now);
        entries.remove(key);
        if (entries.size() >= capacity) entries.pollFirstEntry();

        long until = now + lifetime;
        entries.put(key, new Entry<>(until, value));
        return until;
    }

    private void expire(long now) {
        while (!entries.isEmpty() && entries.firstEntry().getValue().until <= now) entries.pollFirstEntry();
    }

    /** Reading or charging an entry never extends its lifetime. */

    private record Entry<T>(long until, T value) {}
}
