package com.openrac.common.net.packets.model.hello;

import com.openrac.common.utils.EnumUtils;

/**
 * The disc a client plays, as its HELLO names it. Games whose discs share one family (Up Your
 * Arsenal's PAL and NTSC-U) still differ in what they can show, such as rooms past 8 players. The
 * ordinal is the wire byte, so values are only ever appended.
 */

public enum DiscRegion {
    UNKNOWN, // A client that does not say.
    PAL,
    NTSC_U,
    NTSC_J;

    /**
     * Resolves a disc region from its byte.
     * @param id The region byte read from the wire.
     * @return The matching region, UNKNOWN for a byte out of range.
     */

    public static DiscRegion get(int id) {
        DiscRegion region = EnumUtils.get(values(), id);

        // A region newer than this server is one it cannot tell apart.
        return region == null ? UNKNOWN : region;
    }
}
