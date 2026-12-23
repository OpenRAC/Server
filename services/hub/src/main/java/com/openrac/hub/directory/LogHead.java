package com.openrac.hub.directory;

import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;

import com.openrac.hub.system.constants.DirectoryConstants;

/**
 * How far the log got: the last entry's number, hash and time, under the hub that signed it.
 */

final class LogHead {
    private final MVMap<String, String> values;

    /**
     * Opens the head.
     * @param storage The log's storage.
     */

    LogHead(MVStore storage) {
        values = storage.openMap("head");
    }

    /**
     * Moves the head. The caller commits it together with the index.
     * @param hub The hub that signs the log.
     * @param number Last verified sequence.
     * @param digest Its hash.
     * @param time Its ordering time.
     */

    void move(String hub, long number, String digest, long time) {
        values.put("hub", hub);
        values.put("number", Long.toString(number));
        values.put("hash", digest);
        values.put("time", Long.toString(time));
    }

    /**
     * @param hub A hub key.
     * @return Whether the log is empty or was signed by that hub.
     */

    boolean isFrom(String hub) {
        return hub.equals(values.getOrDefault("hub", hub));
    }

    /**
     * @return Latest verified sequence.
     */

    long getNumber() {
        return Long.parseLong(values.getOrDefault("number", "0"));
    }

    /**
     * @return Hash expected by the next entry.
     */

    String getHash() {
        return values.getOrDefault("hash", DirectoryConstants.EMPTY_HASH);
    }

    /**
     * @return The last entry's ordering time.
     */

    long getTime() {
        return Long.parseLong(values.getOrDefault("time", "0"));
    }
}
