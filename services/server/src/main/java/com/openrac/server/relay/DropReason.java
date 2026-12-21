package com.openrac.server.relay;

/**
 * Why a relayed frame did not reach a member, as the counters and the log lines name it.
 */

public enum DropReason {
    INVALID, // Invalid envelope, sender, or game message.
    COMPANION, // A legacy receiver is between halves of a wide publication.
    STALE, // Repeated sequence or retired movement generation.
    RATE, // Replaceable state over its sender's rate.
    FLOOD, // Over the limits no game reaches; the sender is struck.
    SIZE, // Larger than the receiving game takes.
    AUTHORITY, // A host's kind from a member, with RELAY_AUTHORITY=enforce.
    OUTSIDE, // Sent outside a party.
    AWAY, // The receiver's connection dropped and its slot waits.
    REPLACED, // A newer frame of the same state reached a slow receiver first.
    CLOSED // The receiver's connection closed or moved before delivery.
}
