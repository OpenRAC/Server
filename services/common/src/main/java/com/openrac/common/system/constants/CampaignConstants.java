package com.openrac.common.system.constants;

/**
 * Deadlocked's campaign played together: rooms of their own, whose members' games all run the same
 * level from the same input. The server passes their messages on without reading them.
 */

public final class CampaignConstants {
    public static final String FAMILY = "rac4-coop-1";
    public static final int MIN_PLAYERS = 2;
    public static final int MAX_PLAYERS = 4;

    // Room packets of these channels, each a message behind this many bytes.
    public static final int HEADER_BYTES = 3; // The relay kind, the class and the channel.
    public static final int INPUT_CHANNEL = 40; // A player's newest input, which repeats what is not answered.
    public static final int CONTROL_CHANNEL = 41; // What the games agree on.
    public static final int STATE_CHANNEL = 42; // A piece of a game's memory for one member.

    // The sizes of their messages.
    public static final int MIN_INPUT_BYTES = 16;
    public static final int MAX_INPUT_BYTES = 420;
    public static final int MIN_CONTROL_BYTES = 4;
    public static final int MAX_CONTROL_BYTES = 1_024;
    public static final int MIN_STATE_BYTES = 4;
    public static final int MAX_STATE_BYTES = 4_096;

    // The advert a host lists its room with.
    public static final int ADVERT_VERSION = 1;
    public static final int ADVERT_BYTES = 5; // The mission, two bytes, comes last.
    public static final int ADVERT_LEVEL_OFFSET = 1;
    public static final int ADVERT_DIFFICULTY_OFFSET = 2;
    public static final int FIRST_LEVEL = 21;
    public static final int LAST_LEVEL = 35;
    public static final int DIFFICULTIES = 5;
}
