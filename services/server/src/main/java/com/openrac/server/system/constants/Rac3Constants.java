package com.openrac.server.system.constants;

/**
 * Sizes, ranges and offsets of Up Your Arsenal's own messages, as the relay checks them. Offsets
 * count from the message body, after the relay kind and the optional send flags.
 */

public final class Rac3Constants {
    public static final int MAX_CLIENTS = 24; // The widest room the port links.
    public static final int SHORT_PLAYERS = 16; // What the four bits the game has for a player tell apart.
    public static final int RETAIL_CLIENTS = 8; // Slots in the retail layouts. Wider rooms send a second half.
    public static final int FIRST_MAP = 40;
    public static final int LAST_MAP = 55;
    public static final int SKINS = 22;
    public static final int DEATHMATCH_TEAMS = 8;
    public static final int MODE_TEAMS = 2; // Siege and capture the flag.
    public static final int NAME_BYTES = 16;
    public static final int CLAN_TAG_BYTES = 5;
    public static final int UNSET_SHORT = 65_535;
    public static final int UNSET_BYTE = 255;

    public static final int UNDEFINED_SEND_FLAGS = 0x2F; // Bits of a typed packet's flag byte the game never sets.
    public static final int RELIABLE_SEND_FLAG = 0x40;

    // Net objects: a player, or the settings in three sizes.
    public static final int PLAYER_OBJECT_BYTES = 160;
    public static final int SHORT_SETTINGS_BYTES = 436; // Without a revision.
    public static final int REVISION_SETTINGS_BYTES = 440;
    public static final int FULL_SETTINGS_BYTES = 444;
    public static final int WIDE_SETTINGS_BYTES = 740; // The half with the slots past eight, without a revision.
    public static final int TALKING_BYTES = 8; // Added to that half past sixteen slots: who is talking.
    public static final int OBJECT_CLASS_OFFSET = 4;
    public static final int OBJECT_OWNER_OFFSET = 8;
    public static final int OBJECT_CREATOR_OFFSET = 12;
    public static final int PLAYER_UID_OFFSET = 72;
    public static final int PLAYER_SLOT_OFFSET = 100;

    public static final int SETTINGS_DATA_OFFSET = 16; // The game's settings structure starts here.
    public static final int SETTINGS_PLAYERS_OFFSET = 392;
    public static final int SETTINGS_MAP_OFFSET = 396;
    public static final int SETTINGS_MODE_OFFSET = 400;
    public static final int SETTINGS_RULES_OFFSET = SETTINGS_DATA_OFFSET + 0x184;
    public static final int SETTINGS_FRAG_LIMIT_OFFSET = SETTINGS_DATA_OFFSET + 0x197;
    public static final int SETTINGS_CAPTURE_TARGET_OFFSET = SETTINGS_DATA_OFFSET + 0x198;
    public static final int SETTINGS_TEAMS_OFFSET = SETTINGS_DATA_OFFSET + 0x19D;

    // Seat columns in blocks: names, clan tags, then five rows of shorts.
    public static final int WIDE_SEATS_OFFSET = 4;
    public static final int SEAT_TAG_COLUMN = 16; // Each column offset is multiplied by the block's seats.
    public static final int SEAT_SKIN_COLUMN = 24;
    public static final int SEAT_TEAM_COLUMN = 26;
    public static final int SEAT_CLIENT_COLUMN = 28;
    public static final int SEAT_STATE_COLUMN = 30;
    public static final int SEAT_TAG_BYTES = 8;
    public static final int MAX_SEAT_STATE = 8;
    public static final int LAUNCHED_SEAT_STATE = 7; // From this state on the first seat's game has launched.

    // The host's room state: three header bytes, then a row per player.
    public static final int ROSTER_HEADER_BYTES = 3;
    public static final int ROSTER_ROW_BYTES = 30;
    public static final int ROSTER_SESSION_BYTES = 8; // Appended per row by newer hosts.

    public static final int WIDE_SCORE_BYTES = 9; // Per player past the eighth.

    // Match events on the MATCH_STATE channel.
    public static final int MATCH_EVENT_OFFSET = 14;
    public static final int MATCH_REASON_OFFSET = 2; // One to five: why the match ended.
    public static final int MATCH_REASONS = 5;
    public static final int FIRST_MATCH_EVENT = 0x80; // This one and the next come from any member.
    public static final int LAST_MEMBER_EVENT = 0x81;
    public static final int MATCH_END_EVENT = 0x82;

    public static final int NO_TEAM = -1; // Mixed teams, or none yet.
    public static final int NO_SLOT = -1; // What the log prints for the settings object.

    // Unit messages.
    public static final int UNIT_CLIENT_OFFSET = 6;
    public static final int UNIT_OPERATION_OFFSET = 10;
    public static final int UNIT_UID_OFFSET = 14;
    public static final int UNIT_ARGUMENT_OFFSET = 22;
    public static final int UNIT_HEADER_BYTES = 24;
    public static final int MAX_UNIT_BYTES = 128;
    public static final int MAX_UNIT_GROUP = 10;
    public static final int MAX_UNIT_SPAWN = 4096;
    public static final int UNIT_CLASS_109A = 0x109A; // Classes without a known name keep their number.
    public static final int UNIT_CLASS_SHOCK_DROID = 0x109D;
    public static final int UNIT_CLASS_109F = 0x109F;
    public static final int UNIT_CLASS_1A1B = 0x1A1B;
    public static final int UNIT_CLASS_19F6 = 0x19F6;
    public static final int UNIT_CLASS_1A91 = 0x1A91;

    // Where a message names a player.
    public static final int UID_FIFTH_BIT = 1 << 23; // The creator's, past sixteen players.
    public static final int SHORT_PLAYER_MASK = 15; // The game's four bits.
    public static final int LARGE_PLAYER_MASK = 31; // The same with the fifth.
    public static final int SHOT_UNUSED_BITS = 48; // Always clear in the game's own shots.
    public static final int SHOT_PLAYER_OFFSET = 4;
    public static final int PUSH_PLAYER_OFFSET = 15;
    public static final int PUSH_SLOT_OFFSET = 17;

    // Slot states on the SLOT_UPDATE channel.
    public static final int SLOT_STATE_OFFSET = 8;
    public static final int FIRST_HOST_SLOT_STATE = 2; // These go from the host to one recipient.
    public static final int LAST_HOST_SLOT_STATE = 4;
    public static final int IN_GAME_SLOT_STATE = 8;

    // The match as it stands: request number, part number, part count, data.
    public static final int WORLD_HEADER_BYTES = 6;
    public static final int WORLD_PART_BYTES = 1024;

    // The port's hit claim: both players, then where and how hard.
    public static final int HIT_CLAIM_BYTES = 52;
    public static final int HIT_CLAIM_TARGET_OFFSET = 2;
    public static final int HIT_CLAIM_SHOOTER_OFFSET = 3;
    public static final int HIT_CLAIM_FLOATS_OFFSET = 18;
    public static final int HIT_CLAIM_FLOATS = 9;

    // A host's list advert: the version byte, then the game's settings.
    public static final int ADVERT_VERSION = 1;
    public static final int MIN_ADVERT_BYTES = 361;
    public static final int MAX_ADVERT_BYTES = 512;
    public static final int ADVERT_NAME_OFFSET = 41;
    public static final int ADVERT_NAME_END = 105;
    public static final int ADVERT_ROW_BYTES = 18;
    public static final int MAX_ADVERT_ROWS = 8;
    public static final int ADVERT_MAPS = 16;

    // Bytes of a refused send the verbose log shows.
    public static final int LOGGED_PACKET_BYTES = 64;
    public static final int LOGGED_OBJECT_BYTES = 768;
}
