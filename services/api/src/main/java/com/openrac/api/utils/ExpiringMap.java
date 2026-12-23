package com.openrac.api.utils;

import java.util.LinkedHashMap;

/**
 * A bounded map whose entries all live equally long. Reading an entry never extends its life, so the
 * order of insertion is also the order of expiry. Callers take care of threads.
 * @param <T> What it holds.
 */

public final class ExpiringMap<T> {
    private final LinkedHashMap<String, Entry<T>> entries = new LinkedHashMap<>();
    private final int capacity;
    private final long lifetime;

    /**
     * @param capacity The most entries. The oldest makes room for a new one.
     * @param lifetime How long each one lives, in milliseconds.
     */

    public ExpiringMap(int capacity, long lifetime) {
        this.capacity = capacity;
        this.lifetime = lifetime;
    }

    /**
     * @param key An entry's key.
     * @param now The current time in milliseconds.
     * @return Its value, or null once it expired.
     */

    public T get(String key, long now) {
        expire(now);
        Entry<T> entry = entries.get(key);
        return entry == null ? null : entry.value;
    }

    /**
     * @param key An entry's key.
     * @param now The current time in milliseconds.
     * @return The value it had, or null once it expired.
     */

    public T remove(String key, long now) {
        expire(now);
        Entry<T> entry = entries.remove(key);
        return entry == null ? null : entry.value;
    }

    /**
     * @param key An entry's key.
     * @param value Its value.
     * @param now The current time in milliseconds.
     * @return When it expires.
     */

    public long put(String key, T value, long now) {
        expire(now);
        entries.remove(key);
        // Never let a flood of keys grow the map.
        if (entries.size() >= capacity) entries.pollFirstEntry();

        long until = now + lifetime;
        entries.put(key, new Entry<>(until, value));
        return until;
    }

    /**
     * Forgets what has lived long enough.
     * @param now The current time in milliseconds.
     */

    private void expire(long now) {
        while (!entries.isEmpty() && entries.firstEntry().getValue().until <= now) entries.pollFirstEntry();
    }

    /**
     * @param until When it expires.
     * @param value What it holds.
     * @param <T> What it holds.
     */

    private record Entry<T>(long until, T value) {}
}
