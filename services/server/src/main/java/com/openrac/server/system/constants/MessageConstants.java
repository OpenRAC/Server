package com.openrac.server.system.constants;

/**
 * What the relayed messages of every online game have in common. Offsets count from the message
 * body, after the relay kind and the optional send flags.
 */

public final class MessageConstants {
    public static final int MAX_CLIENTS = 24; // The widest room the port links.
    public static final int SHORT_PLAYERS = 16; // What the four bits the game has for a player tell apart.
    public static final int SKINS = 22;
    public static final int NAME_BYTES = 16;
    public static final int UNSET_BYTE = 255;

    public static final int UNDEFINED_SEND_FLAGS = 0x2F; // Bits of a typed packet's flag byte the game never sets.
    public static final int RELIABLE_SEND_FLAG = 0x40;

    // The numbers ahead of every net object, after its id.
    public static final int OBJECT_CLASS_OFFSET = 4;
    public static final int OBJECT_OWNER_OFFSET = 8;
    public static final int OBJECT_CREATOR_OFFSET = 12;

    public static final int NO_TEAM = -1; // Mixed teams, or none yet.
    public static final int NO_SLOT = -1; // What the log prints for the settings object.

    // Where a message names a player.
    public static final int UID_FIFTH_BIT = 1 << 23; // The creator's, past sixteen players.
    public static final int SHORT_PLAYER_MASK = 15; // The game's four bits.
    public static final int LARGE_PLAYER_MASK = 31; // The same with the fifth.
    public static final int SHOT_UNUSED_BITS = 48; // Always clear in the game's own shots.
    public static final int SHOT_PLAYER_OFFSET = 4;
    public static final int PUSH_PLAYER_OFFSET = 15;
    public static final int PUSH_SLOT_OFFSET = 17;

    // A movement packet: a fixed head, packed fields, then perhaps a state.
    public static final int STREAM_HEADER_BYTES = 32;
    public static final int STREAM_FLAGS_OFFSET = 25;
    public static final int STREAM_STATE_BYTES = 17;
    public static final int STREAM_PLACE_BYTES = 10; // The place, counted from the size.

    // The port's hit claim: both players, then where and how hard.
    public static final int HIT_CLAIM_BYTES = 52;
    public static final int HIT_CLAIM_TARGET_OFFSET = 2;
    public static final int HIT_CLAIM_SHOOTER_OFFSET = 3;
    public static final int HIT_CLAIM_FLOATS_OFFSET = 18;
    public static final int HIT_CLAIM_FLOATS = 9;

    // Bytes of a refused send the verbose log shows.
    public static final int LOGGED_PACKET_BYTES = 64;
    public static final int LOGGED_OBJECT_BYTES = 768;
}
