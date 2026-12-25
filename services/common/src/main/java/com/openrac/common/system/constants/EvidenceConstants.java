package com.openrac.common.system.constants;

/**
 * What an automatic report carries for the staff: where it comes from, and the layout of its samples.
 * Regions, the hub and the website read the same bytes.
 */

public class EvidenceConstants {
    // Where a report comes from.
    public static final String CLAIM = "PLAYER_CLAIM"; // Another player's game.
    public static final String GAP = "SERVER_GAP"; // The region saw traffic stop.
    public static final String IDLE = "SELF_IDLE"; // The player's own game.

    // Why a region reports something without samples.
    public static final String GAP_REASON = "TRAFFIC_GAP";
    public static final String IDLE_REASON = "AFK";
    public static final int MIN_GAP_MS = 3_000;
    public static final int MIN_IDLE_MS = 120_000;

    // The samples: rows from the oldest to the moment of the incident.
    public static final int ROW_BYTES = 20;
    public static final int MAX_ROWS = 61;
    public static final int MAX_AGE_MS = 60_000;
    public static final int MAX_MASK = 63; // One bit per check.
    public static final int MAX_WEAPON = 15; // In Up Your Arsenal, as the next.
    public static final int MAX_VEHICLE = 3;
    public static final int DEADLOCKED_MAX_WEAPON = 19;
    public static final int DEADLOCKED_MAX_VEHICLE = 4;
    public static final int UNKNOWN_VEHICLE = 255;

    // Where a row holds what is checked.
    public static final int WEAPON_OFFSET = 10;
    public static final int VEHICLE_OFFSET = 11;
    public static final int MASK_OFFSET = 13;
    public static final int DAMAGE_WEAPON_OFFSET = 19;

    // Units of the samples.
    public static final double POSITION_UNITS = 64; // Per world unit.
    public static final double HEALTH_UNITS = 100; // Per hit point.

    // The match it happened in.
    public static final int LAST_SLOT = 23;
    public static final int NO_SLOT = -1;
}
