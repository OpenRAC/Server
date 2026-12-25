package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.CapabilityConstants;

/**
 * What a client says in HELLO and how long its session lives: the text lengths, the relay
 * protocols this server speaks, and the silences and absences it allows.
 */

public class SessionConstants {
    public static final int MAX_NAME_LENGTH = 16;
    public static final int MAX_GREETING_NAME_BYTES = 128; // Read before the name is trimmed.
    public static final int MAX_VERSION_LENGTH = 32;
    public static final int MAX_BUILD_LENGTH = 32;
    public static final int MAX_TOKEN_LENGTH = 64; // A hub session token is 43.
    public static final int MAX_LOCAL_PLAYERS = 4; // Game slots one console may fill.

    // HELLO's relay protocol below the lowest is told to update.
    public static final int CURRENT_PROTOCOL = 1;
    public static final int MIN_CLIENT_PROTOCOL = Math.clamp(Environment.getInt("MIN_CLIENT_PROTOCOL", 0), 0, 65535);
    public static final int MAX_CLIENT_PROTOCOL = Math.clamp(Environment.getInt("MAX_CLIENT_PROTOCOL", 65535), MIN_CLIENT_PROTOCOL, 65535);

    // Extensions that work on a server without key login.
    public static final int KEYLESS_EXTENSIONS = CapabilityConstants.EXT_PING | CapabilityConstants.EXT_ROOMS | CapabilityConstants.EXT_INVITES
            | CapabilityConstants.EXT_FILTERS | CapabilityConstants.EXT_ADMIN | CapabilityConstants.EXT_MODERATOR | CapabilityConstants.EXT_FAIRPLAY
            | CapabilityConstants.EXT_NOTICES | CapabilityConstants.EXT_SCORE_PING | CapabilityConstants.EXT_VOICE_MUTE | CapabilityConstants.EXT_QUICK_MATCH
            | CapabilityConstants.EXT_MAPS;

    /* A dropped player keeps its slot this long; a client that has not been heard from for the
       idle time is taken for dropped, as a machine that dies closes nothing. */
    public static final int RESUME_SECONDS = Environment.getInt("RESUME_SECONDS", 120);
    public static final int PARTY_IDLE_SECONDS = Environment.getInt("PARTY_IDLE_SECONDS", 5);
    public static final int KEEP_ALIVE_IDLE_SECONDS = Environment.getInt("KEEP_ALIVE_IDLE_SECONDS", 30); // Covers a map load.
    public static final int LOAD_IDLE_SECONDS = Environment.getInt("LOAD_IDLE_SECONDS", 120); // The longest silence LOADING asks for.
    public static final int MAX_AWAY_LOBBY = 2048; // Dropped players of the public rooms who may still come back.
    public static final int NO_PACKET_COUNT = -1; // A resume that does not say what it got.

    // Round trips are measured with the nonce in a TIME reply.
    public static final int LATENCY_ANSWER_MILLIS = 10_000; // A later echo is no measurement.
    public static final int LATENCY_FRESH_MILLIS = 15_000; // An older sample no longer counts.
}
