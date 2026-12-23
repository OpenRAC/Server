package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.RoomConstants;

/**
 * Mod sets behind short codes: request sizes and rates, and what is kept.
 */

public final class ModSetConstants {
    public static final int MODSET_MAX_BODY_BYTES = Environment.getInt("MODSET_MAX_BODY_BYTES", 16_384); // Compressed.
    public static final int MODSET_MAX_JSON_BYTES = Environment.getInt("MODSET_MAX_JSON_BYTES", 65_536); // Inflated.
    public static final int MODSET_MAX_MODS = 40;

    public static final int MODSET_CODE_LENGTH = 8; // 40 bits of the alphabet below.
    public static final String CODE_ALPHABET = RoomConstants.CODE_ALPHABET;

    public static final int MODSET_PUTS_PER_MINUTE = Environment.getInt("MODSET_PUTS_PER_MINUTE", 10); // Per address.
    public static final int MODSET_GETS_PER_MINUTE = Environment.getInt("MODSET_GETS_PER_MINUTE", 60); // Per address.

    public static final String MODSET_FILE = Environment.getString("MODSET_FILE", "data/modsets.bin");
    public static final int MODSET_CAPACITY = Environment.getInt("MODSET_CAPACITY", 50_000);
    public static final int MODSET_TTL_DAYS = Environment.getInt("MODSET_TTL_DAYS", 30); // Refreshed by each read.
    public static final int MODSET_SAVE_MINUTES = Environment.getInt("MODSET_SAVE_MINUTES", 5);

    public static final int MODSET_FORMAT = 1; // The launcher's format this store takes.

    // Longest values of a set, in characters.
    public static final int MAX_ID_LENGTH = 64;
    public static final int MAX_TEXT_LENGTH = 64;
    public static final int MAX_VALUE_LENGTH = 256;
    public static final int CHECKSUM_LENGTH = 64; // SHA-256 in hex.
    public static final int COMMIT_LENGTH = 40; // A whole git hash.

    public static final int MAX_DISCS = 8;
    public static final int MAX_SETTINGS = 64; // Per mod.

    // The store's file starts with these two.
    public static final int FILE_MAGIC = 0x4F524D53; // "ORMS".
    public static final int FILE_VERSION = 1;
}
