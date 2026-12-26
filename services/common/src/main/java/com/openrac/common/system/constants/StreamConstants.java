package com.openrac.common.system.constants;

/**
 * Where the games' movement message keeps what others than its reader need of it. All offsets count
 * from the message's first byte.
 */

public final class StreamConstants {
    public static final int LOCAL_PLAYERS = 2; // The stream names two players per console.
    public static final int NUMBER_OFFSET = 0x16; // The packet's number, which its parts share.
    public static final int ORDINAL_OFFSET = 0x17; // The high byte of the word at +0x14.
    public static final int VIEW_MASK = 0x0C; // In that byte: what the first words are.
    public static final int PART = 0x08; // There: only the first ticks are real.
    public static final int ODD_MASK = 0xC0; // In a part's byte: one or three ticks, not two.
    public static final int ONE_TICK = 0x40; // Under that mask: a single tick.
    public static final int THREE_TICKS = 0x80; // Games write this and read any other odd pattern as it.
    public static final int TICKS = 4; // In a whole packet.
    public static final int FULL = 0x01; // In that byte: a full state follows the ticks.
}
