package com.openrac.hub.system.constants;

/**
 * Bounds of what a game server reports. Every server may send a report, so none of it is trusted.
 */

public class TelemetryConstants {
    public static final int MAX_HISTORY = 4096; // Events kept for the API to poll.
    public static final int MAX_SCORES = 4096; // Trust scores one command carries.

    // One report.
    public static final int MAX_ROOMS = 2048;
    public static final int MAX_MEMBERS = 4096;
    public static final int MAX_EVENTS = 512;
    public static final int MAX_FLAGS = 64;
    public static final int MAX_COUNTERS = 64; // Drop reasons one member lists.

    // One room.
    public static final String ROOM_PATTERN = "[A-Z0-9]{6}";
    public static final String GAME_PATTERN = "[!-~]{1,32}";
    public static final int MAX_ROOM_LENGTH = 6;
    public static final int MAX_DESCRIPTION_LENGTH = 128;
    public static final int MAX_ADVERT_LENGTH = 4096;
    public static final int MAX_PLAYERS = 24;

    // One member.
    public static final int MAX_FIELD_LENGTH = 64; // Its name, address, version, mod set and key.
    public static final int MAX_BUILD_LENGTH = 128;
    public static final int MAX_INTEGRITY_LENGTH = 32;

    // One event.
    public static final String REASON_PATTERN = "[A-Z0-9_]{1,48}";
    public static final String CHANNEL_PATTERN = "[A-Z0-9_]{0,48}";
    public static final long MAX_MATCH_MS = 31_536_000_000L; // A year.

    // Moderation decisions made in a game, until the API has stored them.
    public static final int MAX_SUBMISSIONS = 512;
    public static final int SUBMISSION_PAGE = 32;
    public static final int MAX_SUBJECT_LENGTH = 64;
    public static final int MAX_RECORD_LENGTH = 512; // One line of evidence.
    public static final String SUBMISSION_ID_PATTERN = "[0-9a-f-]{36}";
    public static final String SUBMISSION_ROOM_PATTERN = "[A-Z0-9]{0,6}";
}
