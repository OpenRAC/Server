package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;

import java.util.Set;

/**
 * Sanctions and trust: where they are stored, who owns the server, which ban lists it follows and
 * what a new player may do before it is trusted.
 */

public final class ModerationConstants {
    public static final String MODERATION_DIR = Environment.getString("MODERATION_DIR", "data/moderation");
    public static final String SERVER_OWNER_KEY = Environment.getString("SERVER_OWNER_KEY", ""); // Empty: nobody owns the server in game.
    public static final String APPEAL_URL = Environment.getString("APPEAL_URL", "");
    public static final String BAN_LISTS = Environment.getString("BAN_LISTS", "");
    public static final boolean ADMIN_ACTIONS = Environment.getBoolean("ADMIN_ACTIONS", false); // Takes actions the hub sends.

    public static final int TRUSTED_MIN_SCORE = Environment.getInt("TRUSTED_MIN_SCORE", 0);
    public static final int QUICK_CHAT_MATCHES = Environment.getInt("QUICK_CHAT_MATCHES", 3); // Finished matches before free text.

    public static final int REVIEWED_MIN_SCORE = 50; // The trust score below which reviews count against a player.
    public static final long NEW_KEY_SECONDS = 86_400; // Quick Match pairs keys younger than this with each other.

    public static final int MAX_RULES = 4096;
    public static final long FOREVER = Long.MAX_VALUE; // The deadline of a permanent sanction.
    public static final Set<Integer> SANCTION_MINUTES = Set.of(0, 10, 60, 1_440, 10_080, 43_200); // What the game's menu offers.
    public static final int NAME_TAG_DIGITS = 4; // Of the key, after a name two players share.
    public static final int MAX_PENDING_REPORTS = 256;
    public static final long REPORT_REPEAT_MS = 86_400_000; // One case per player and game in this time.

    // What a sanction packet has room for, in encoded bytes.
    public static final int MAX_AUTHOR_BYTES = 64;
    public static final int MAX_REASON_BYTES = 128;
    public static final int MAX_URL_BYTES = 256;

    public static final int SANCTION_ROOM_FLAG = 1; // It ends with this game.
    public static final int SANCTION_CLOSING_FLAG = 2; // The connection closes after it.

    // Text of the in-game admin and report menus, in encoded bytes.
    public static final int MAX_ISSUER_BYTES = 64;
    public static final int MAX_NOTE_BYTES = 256;
    public static final int MAX_BROADCAST_BYTES = 256;
    public static final String LOBBY_SETTINGS_PREFIX = "{RATCHET3_LOBBY_SETTINGS}"; // The game reads such a message as settings.
    public static final int MAX_LISTED_DESCRIPTION_BYTES = 64;
    public static final int ADMIN_PAGE_ROWS = 16; // A full page fits one control frame even with the longest texts.

    public static final int MAX_ROSTER = 64;
    public static final int LEGACY_ROSTER = 32; // Older role readers accept at most this many entries.

    // Decisions waiting for the hub's answer.
    public static final int MAX_WAITING_ACTIONS = 256;
    public static final int MAX_WAITING_AUDITS = 512;
    public static final int RETRIED_ACTIONS = 16; // Sent again with each heartbeat.

    // Evidence each session keeps for its player's reports, in milliseconds.
    public static final int EVIDENCE_WINDOW_MS = 120_000;
    public static final int EVENT_WINDOW_MS = 60_000; // Room events attached to an older client's report.
    public static final int SAMPLE_TOLERANCE_MS = 2_000; // Between a sample and the movement the server relayed.
    public static final int SAMPLE_WINDOW_MS = EVIDENCE_WINDOW_MS - SAMPLE_TOLERANCE_MS; // Movement may precede its sample.
    public static final int TRACE_WINDOW_MS = 62_000; // Movement times a report shows.
    public static final int WITNESS_WINDOW_MS = 60_000;
    public static final int NO_SLOT = 255; // In a report without samples.
    public static final int MAX_SAMPLES = 2880; // Two minutes of a full room, once a second.
    public static final int MAX_REPORTED_SAMPLES = 60;
    public static final int MAX_SAMPLE_SLOTS = 24;
    public static final int MAX_SAMPLE_AGE_MS = 60_000;
    public static final int SAMPLE_WEAPON_OFFSET = 10; // Into a sample's row, behind its age.
    public static final int SAMPLE_VEHICLE_OFFSET = 11;
    public static final int SAMPLE_CHECKS_OFFSET = 13;
    public static final int SAMPLE_DAMAGE_WEAPON_OFFSET = 19;
    public static final int MAX_MOVEMENTS = 120;
    public static final int SAMPLE_DIGEST_LENGTH = 32; // Hex digits kept per movement and sample.
    public static final int MIN_CHAT_RECORD_BYTES = 12;
    public static final int MAX_CHAT_RECORD_BYTES = 512;
    public static final int EMPTY_RECORD_COST = 80; // Memory charged for an entry, with and without a record.
    public static final int RECORD_COST = 192;

    // Ban lists from other operators.
    public static final int MAX_BAN_LISTS = 8;
    public static final int BAN_LIST_REFRESH_MINUTES = 15;
    public static final int MAX_FORWARDED_REPORTS = 8; // On their way to a list's operator at once.
    public static final int FORWARD_CONNECT_SECONDS = 5;
    public static final int FORWARD_TIMEOUT_SECONDS = 10;
    public static final int MAX_FORWARD_ANSWER_BYTES = 4096;
}
