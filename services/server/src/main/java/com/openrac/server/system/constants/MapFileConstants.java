package com.openrac.server.system.constants;

import java.util.Set;

/**
 * The start of an .openrac-map file: its header and its table of blocks. Numbers are little endian.
 */

public final class MapFileConstants {
    public static final String MAGIC = "ORACMAP1";
    public static final int SIZE_OFFSET = 8;
    public static final int BASE_OFFSET = 12;
    public static final int BASE_PADDING_OFFSET = 14;
    public static final int NAME_OFFSET = 16;
    public static final int MAKER_OFFSET = 48;
    public static final int COUNT_OFFSET = 80;
    public static final int COUNT_PADDING_OFFSET = 84;
    public static final int TABLE_OFFSET = 96;

    public static final int NAME_FIELD_BYTES = 32;
    public static final int MAX_NAME_LENGTH = 20;
    public static final int MAX_MAKER_LENGTH = 31;

    public static final int TAG_BYTES = 4;
    public static final int BLOCK_ROW_BYTES = 16; // Tag, offset, size and a zero.
    public static final int BLOCK_OFFSET_FIELD = 4; // Where a row keeps each, after its tag.
    public static final int BLOCK_SIZE_FIELD = 8;
    public static final int BLOCK_ZERO_FIELD = 12;
    public static final int BLOCK_ALIGNMENT = 16;
    public static final int MAX_BLOCKS = 16;

    // A map needs one of these. Pictures only show in menus.
    public static final Set<String> CONTENT_TAGS = Set.of(
            "OBJS", "BORW", "AREA", "SPWN", "SETT", "COLL", "TERR", "TIES", "SHRB");
    public static final Set<String> PICTURE_TAGS = Set.of("PHOT", "PLAN");
}
