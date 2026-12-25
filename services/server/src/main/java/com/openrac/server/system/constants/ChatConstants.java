package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;

import java.util.Set;

/**
 * Chat: the message size, the rates per connection and session, and the public rooms with what
 * they keep of the last lines.
 */

public class ChatConstants {
    public static final int MAX_CHAT_LENGTH = 128; // Encoded bytes.

    // Messages per connection: a burst, then the steady rate per second.
    public static final int CHAT_BURST = Environment.getInt("CHAT_BURST", 5);
    public static final int CHAT_PER_SECOND = Environment.getInt("CHAT_PER_SECOND", 1);

    public static final int MAX_STACKED_MARKS = 4; // Accents on one letter; the game client keeps two.
    public static final int REFUSED_CHANNEL = 3; // Tells the sender why its line went nowhere.
    public static final int MAX_QUICK_MESSAGE = 7; // The last phrase every client has.

    // The game client's newer presets, sent as text. A key limited to quick chat may send them.
    public static final Set<String> QUICK_TEXTS = Set.of("Good luck, have fun", "Ready", "One more?", "I have the flag!",
            "They have our flag!", "Take the nodes", "Nice shot!", "Get in!");

    // Code points that draw nothing or break a line.
    public static final int HANGUL_CHOSEONG_FILLER = 0x115F;
    public static final int HANGUL_JUNGSEONG_FILLER = 0x1160;
    public static final int LINE_SEPARATOR = 0x2028;
    public static final int PARAGRAPH_SEPARATOR = 0x2029;
    public static final int BRAILLE_BLANK = 0x2800;
    public static final int HANGUL_FILLER = 0x3164;
    public static final int HALFWIDTH_HANGUL_FILLER = 0xFFA0;

    // Ranges Unicode keeps for invisible code points (Default_Ignorable_Code_Point). An unassigned one draws nothing.
    public static final int RESERVED_INVISIBLE = 0x2065;
    public static final int FIRST_RESERVED_SPECIAL = 0xFFF0;
    public static final int LAST_RESERVED_SPECIAL = 0xFFF8;
    public static final int FIRST_RESERVED_TAG = 0xE0000;
    public static final int LAST_RESERVED_TAG = 0xE0FFF;

    public static final int MAX_CARD_LABEL = 16;
    public static final int MAX_CARD_VERSION = 32; // Also for the build.
    public static final int MAX_CARD_MODS = 512;
    public static final int LAST_PLATFORM = 4; // The one that names its own build target.
    public static final int LAST_INPUT = 5;

    // Player cards per connection.
    public static final int CARD_BURST = 1;
    public static final double CARDS_PER_SECOND = 0.5;

    public static final int MAX_BLOCKS = 128; // Players one session may block.

    // Requests about rooms: a host answers the clock samples of 23 peers.
    public static final int ROOM_BURST = 32;
    public static final int ROOMS_PER_SECOND = 12;
    public static final int SWITCH_BURST = 2;
    public static final double SWITCHES_PER_SECOND = 0.5;
    public static final int PROBE_BURST = 1;
    public static final double PROBES_PER_SECOND = 0.4;

    public static final int MAX_ROOMS = 32;
    public static final String FALLBACK_ROOM = "Cities"; // When the operator's list has no usable name.
    public static final String EXTRA_ROOM = "Lobby "; // Opened when every room is full, followed by its number.
    public static final int MAX_ROOM_NAME_BYTES = 48;
    public static final int MAX_ROOM_MEMBERS = 64;
    public static final int MAX_PREFERRED_ROOMS = 4096; // Players whose last room is remembered.
    public static final int ROOM_COUNTS_MILLIS = 1000; // Between updates of the member counts.
    public static final int MAX_ROOM_LINES = 20;
    public static final int ROOM_LINE_MILLIS = 120_000;

    // Clients without named rooms draw this many members, the last two chosen.
    public static final int LEGACY_ROSTER = 32;
    public static final int LEGACY_FIXED_ROWS = 30;

    private static final String DEFAULT_ROOMS = "Cities,Siege,CTF,Deathmatch,New players,Clans,Trading,English,Deutsch,Español,Français,Italiano,Polski,Late night";
    public static final String LOBBY_ROOMS = Environment.getString("LOBBY_ROOMS", DEFAULT_ROOMS);
}
