package com.openrac.common.system.constants;

/**
 * Custom maps as clients and servers write them in the MAPS packet.
 */

public final class CustomMapConstants {
    public static final int TICKET_BYTES = 16;
    public static final int HASH_BYTES = 32; // SHA-256.
    public static final int CHUNK_BYTES = 32_768; // The most one DATA frame carries.
    public static final int MAX_OFFERED = 64; // Maps in one OFFER.
    public static final int MAX_NUMBER = 65_535;
    public static final int NO_MAP = 0; // The number that stands for a map of the disc.

    // The disc's maps a custom map can stand on.
    public static final int FIRST_BASE = 40;
    public static final int LAST_BASE = 49;

    // A player's state: the percent downloaded, or one of the two last.
    public static final int STATE_PERCENT = 100;
    public static final int STATE_READY = 200;
    public static final int STATE_FAILED = 201;
}
