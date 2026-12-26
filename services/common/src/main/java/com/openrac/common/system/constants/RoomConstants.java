package com.openrac.common.system.constants;

/**
 * Join codes, room policy and the room list, as clients and servers write them.
 */

public class RoomConstants {
    public static final int CODE_LENGTH = 6; // Characters in a join code.
    public static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // No 0, O, 1 or I, which read alike.
    public static final int PASSWORD_BYTES = 32; // Longest room password, encoded.

    public static final int STATE_ADMITS_JOINS = 1; // STATE's flag bit: a started match still takes newcomers.

    // JOIN2's route byte: how the player came to the room.
    public static final int JOIN_DIRECT = 0; // By its code.
    public static final int JOIN_FIND = 1; // Any suitable room.
    public static final int JOIN_INVITE = 2; // By a signed invitation.

    // A room policy's fields.
    public static final int POLICY_VERSION = 1; // The layout this release reads.
    public static final int PLATFORM_MASK = 31; // Every platform a policy may admit.
    public static final int INPUT_MASK = 63; // Every input device a policy may admit.
    public static final int MAX_POLICY_KEYS = 64; // Most blocked or allowed players it may name.

    public static final int LIST_ADVERTS = 1; // LIST request's flag bit: each listing ends with its advert.

    // A listing's flag bits.
    public static final int LIST_LOCKED = 1; // Joining needs the room's password.
    public static final int LIST_FULL = 2; // No seat is left for this request.
    public static final int LIST_VOICE = 4; // Players may speak.
    public static final int LIST_HIDDEN = 8; // Joined by code or invitation alone.
    public static final int LIST_TRUSTED = 16; // Seats need a trust score.
    public static final int LIST_SUITS = 32; // A Quick Match host that suits this player.
    public static final int LIST_OPEN_MATCH = 64; // Its running match takes this player.

    // Stand for what a listing or roster has no value for.
    public static final int UNKNOWN_CARD = 255; // The device or controller of a host that shows none.
    public static final int UNKNOWN_PING = -1; // No round trip is measured yet.
    public static final int NO_SLOT = 255; // A player outside a room has none.

    // The most one list answer holds.
    public static final int LIST_ROWS = 32; // Rooms.
    public static final int LIST_ADVERT_BYTES = 512; // Bytes of a room's advert.
    public static final int LIST_TEXT_BYTES = 128; // Bytes of a room's description.
}
