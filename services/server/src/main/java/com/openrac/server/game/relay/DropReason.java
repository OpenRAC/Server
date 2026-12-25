package com.openrac.server.game.relay;

/**
 * Why a relayed frame did not reach a member, as the counters and the log lines name it.
 */

public enum DropReason {
    INVALID, // Invalid envelope, sender, or game message.
    COMPANION, // A legacy receiver is between halves of a wide publication.
    STALE, // Repeated sequence or retired movement generation.
    RATE, // Replaceable state, or a copy of an event, over its sender's rate.
    FLOOD, // Over the flood limits, which strikes the sender.
    SIZE, // Larger than the receiving game takes.
    AUTHORITY, // A host's kind from a member, with RELAY_AUTHORITY=enforce.
    OUTSIDE, // Sent outside a party.
    AWAY, // The receiver's connection dropped and its slot waits.
    REPLACED, // A newer state frame replaced it for a slow receiver.
    CLOSED // The receiver's connection closed before delivery.
}
