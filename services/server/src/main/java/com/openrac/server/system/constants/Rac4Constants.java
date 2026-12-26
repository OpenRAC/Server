package com.openrac.server.system.constants;

/**
 * Sizes, ranges and offsets of Deadlocked's own messages, as the relay checks them. Offsets count
 * from the message body, after the relay kind and the optional send flags. A room packet's own
 * bytes start at the third, behind its class and its channel.
 */

public final class Rac4Constants {
    public static final int OWN_SLOTS = 10; // Rows of the game's layouts. Wider rooms send a second half.
    public static final int TEAMS = 10;
    public static final int LOCAL_PLAYERS = 2; // One console's, in split screen.
    public static final int CLAN_FIELD_BYTES = 8;
    public static final int CLAN_TAG_BYTES = 5;

    // Net objects: sixteen bytes of numbers, then the game's own record.
    public static final int OBJECT_HEADER_BYTES = 16;
    public static final int PLAYER_OBJECT_BYTES = OBJECT_HEADER_BYTES + 0xC0;
    public static final int SETTINGS_OBJECT_BYTES = OBJECT_HEADER_BYTES + 0x1C4;
    public static final int PLAYER_SLOT_OFFSET = OBJECT_HEADER_BYTES + 0x54;

    public static final int SETTINGS_NAMES_OFFSET = OBJECT_HEADER_BYTES;
    public static final int SETTINGS_CLANS_OFFSET = OBJECT_HEADER_BYTES + 0xA0;
    public static final int SETTINGS_SKINS_OFFSET = OBJECT_HEADER_BYTES + 0xF0;
    public static final int SETTINGS_TEAMS_OFFSET = OBJECT_HEADER_BYTES + 0xFA;
    public static final int SETTINGS_CLIENTS_OFFSET = OBJECT_HEADER_BYTES + 0x104;
    public static final int SETTINGS_STATES_OFFSET = OBJECT_HEADER_BYTES + 0x10E;
    public static final int SETTINGS_RANKS_OFFSET = OBJECT_HEADER_BYTES + 0x124; // Two floats for each player.
    public static final int SETTINGS_MAP_OFFSET = OBJECT_HEADER_BYTES + 0x1A4;
    public static final int SETTINGS_PLAYERS_OFFSET = OBJECT_HEADER_BYTES + 0x1A6;
    public static final int SETTINGS_MODE_OFFSET = OBJECT_HEADER_BYTES + 0x1A9;
    public static final int MAX_SEAT_STATE = 8;
    public static final int LAUNCHED_SEAT_STATE = 7; // From this state on the first seat's game has launched.

    // The settings past ten: always fourteen rows, a column at a time.
    public static final int WIDE_ROWS = MessageConstants.MAX_CLIENTS - OWN_SLOTS;
    public static final int WIDE_SETTINGS_BYTES = Integer.BYTES + 40 * WIDE_ROWS;
    public static final int WIDE_NAMES_OFFSET = Integer.BYTES;
    public static final int WIDE_CLANS_OFFSET = Integer.BYTES + 16 * WIDE_ROWS;
    public static final int WIDE_SKINS_OFFSET = Integer.BYTES + 24 * WIDE_ROWS;
    public static final int WIDE_TEAMS_OFFSET = Integer.BYTES + 25 * WIDE_ROWS;
    public static final int WIDE_CLIENTS_OFFSET = Integer.BYTES + 26 * WIDE_ROWS;
    public static final int WIDE_STATES_OFFSET = Integer.BYTES + 27 * WIDE_ROWS;
    public static final int WIDE_RANKS_OFFSET = Integer.BYTES + 28 * WIDE_ROWS;

    // The match's state, which also brings its end.
    public static final int MATCH_STATE_BYTES = 0x4E8;
    public static final int MATCH_REASON_OFFSET = 2;
    public static final int MATCH_EVENT_OFFSET = 14;
    public static final int MATCH_END_EVENT = 0x82;
    public static final int MATCH_TEAM_SCORES_OFFSET = 16;
    public static final int MATCH_WINNING_TEAM_OFFSET = 46;
    public static final int MATCH_WINNING_PLAYER_OFFSET = 50;
    public static final int MATCH_TABLES_OFFSET = 58; // Every table of ten players, one after the other.

    // Where a table starts, in bytes for each player of the half.
    public static final int SCORE_BYTES = 120;
    public static final int KILLS_COLUMN = 88;
    public static final int DEATHS_COLUMN = 90;
    public static final int SUICIDES_COLUMN = 92;
    public static final int CAPTURES_COLUMN = 104;
    public static final int SAVES_COLUMN = 105;
    public static final int HILL_COLUMN = 106; // Seconds, a float.
    public static final int JUGGERNAUT_COLUMN = 110; // Seconds, a float.
    public static final int CONQUEST_COLUMN = 118;

    // The other channels' packets.
    public static final int VEHICLE_BYTES = 0x18;
    public static final int SHORT_VEHICLE_BYTES = 0x12; // Without its turret.
    public static final int VEHICLE_CATEGORY = 2; // In the last byte of its id.
    public static final int MINE_KIND = 14; // A damage event of a mine, laid out differently.
    public static final int FIRST_DAMAGE_KIND = 6; // Without the top bit.
    public static final int DAMAGE_KIND_OFFSET = 26;
    public static final int EVENT_HEADER_BYTES = 12; // Of a network object's event, before its arguments.
    public static final int KILL_WEAPONS = 26;
    public static final int FIRST_KILL_TEXT = 0x2C49;
    public static final int LAST_KILL_TEXT = 0x2C58;
    public static final int FIRST_KILL_LINE = 0x58E;
    public static final int LAST_KILL_LINE = 0x59F;
    public static final int MAX_JOIN_ANSWER = 7;

    // The rest of a hit claim.
    public static final int CLAIM_WEAPON_OFFSET = 4;
    public static final int LAST_CLAIM_WEAPON = 3; // The wrench, the Dual Vipers and the Magma Cannon.
    public static final int CLAIM_BITS_OFFSET = 5;
    public static final int CLAIM_BITS = 3; // It pushes, and it hits the target's vehicle.
    public static final int CLAIM_FLAGS_OFFSET = 14;
    public static final int CLAIM_FLAGS = 0x0081FDE1; // Those the game sets for the three weapons.
    public static final int CLAIM_DAMAGE_OFFSET = 18;
    public static final int CLAIM_PUSH_OFFSET = 26;
    public static final int CLAIM_PUSH_FLOATS = 4;
    public static final int CLAIM_PLACE_OFFSET = 42;
    public static final int CLAIM_PLACE_FLOATS = 3;
    public static final float CLAIM_LIMIT = 10_000; // No damage and no push is that large.
    public static final float MAP_LENGTH = 1_024;

    // The host's rules, in its advert and its rules packet.
    public static final int RULES_BYTES = 0x58;
    public static final int FRAG_LIMIT_RULE = 0x19;
    public static final int CAPTURE_LIMIT_RULE = 0x1A;
    public static final int POINT_LIMIT_RULE = 0x1B;
    public static final int NODES_RULE = 0x1C;
    public static final int HILL_LIMIT_RULE = 0x1D;
    public static final int SURVIVOR_RULE = 0x1E;
    public static final int TEAMS_RULE = 0x22;

    // A host's list advert.
    public static final int ADVERT_VERSION = 1;
    public static final int ADVERT_BYTES = 126;
    public static final int ADVERT_NAME_OFFSET = 6;
    public static final int ADVERT_NAME_BYTES = 32;
    public static final int ADVERT_RULES_OFFSET = ADVERT_NAME_OFFSET + ADVERT_NAME_BYTES;
}
