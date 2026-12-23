package com.openrac.common.net.datagrams;

import com.openrac.common.utils.EnumUtils;

/**
 * Every datagram kind on the UDP socket. A constant's ordinal is the kind byte, so new kinds are
 * only ever appended.
 */

public enum Datagrams {
    BIND, // Client binds or refreshes its address, with no payload.
    STATE; // Game state: a target or sender id, then opaque bytes.

    /**
     * Resolves a datagram kind from its byte.
     * @param id The kind byte read from the datagram.
     * @return The matching kind, or null if the byte is out of range.
     */

    public static Datagrams get(int id) {
        return EnumUtils.get(values(), id);
    }
}
