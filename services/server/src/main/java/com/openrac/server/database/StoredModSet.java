package com.openrac.server.database;

/**
 * One mod set the store keeps behind its code.
 */

final class StoredModSet {
    private final byte[] body;
    private final String hash;

    private long readAt; // When it was last read, in milliseconds.

    /**
     * @param body The compressed set.
     * @param hash Its canonical hash.
     * @param readAt When it was last read.
     */

    StoredModSet(byte[] body, String hash, long readAt) {
        this.body = body;
        this.hash = hash;
        this.readAt = readAt;
    }

    /**
     * @return The compressed set.
     */

    byte[] getBody() {
        return body;
    }

    /**
     * @return Its canonical hash.
     */

    String getHash() {
        return hash;
    }

    /**
     * @return When it was last read, in milliseconds.
     */

    long getReadAt() {
        return readAt;
    }

    /**
     * @param readAt When it was last read, in milliseconds.
     */

    void setReadAt(long readAt) {
        this.readAt = readAt;
    }
}
