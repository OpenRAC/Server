package com.openrac.server.system.constants;

import java.util.concurrent.TimeUnit;

/**
 * Fair play: what players may report of each other, and what counts as a gap or as standing still.
 * Times are nanoseconds on the monotonic clock.
 */

public final class FairPlayConstants {
    // The multiplayer maps, and the overlays loaded for them.
    public static final int FIRST_MAP = 40;
    public static final int LAST_MAP = 55;
    public static final int MAPS_PER_MODE = 10; // An overlay and its map share the last digit.
    public static final int LAST_MODE = 2;
    public static final int WHOLE_CONSOLE = -1; // In place of a slot, when no single player is meant.

    // Reports, after the generation.
    public static final int ACTIVITY_BYTES = 2;
    public static final int CLAIM_HEADER_BYTES = 9;
    public static final long CLAIM_WINDOW = TimeUnit.SECONDS.toNanos(60); // One vote per player and target.

    // A stream this long without movement has a gap.
    public static final long TRAFFIC_GAP = TimeUnit.SECONDS.toNanos(3);
    public static final long GAP_REPORT_INTERVAL = TimeUnit.SECONDS.toNanos(60);

    // Three gaps in a minute make a host unstable for a while.
    public static final long GAP_WINDOW = TimeUnit.SECONDS.toNanos(60);
    public static final long UNSTABLE_TIME = TimeUnit.SECONDS.toNanos(10);

    // Activity summaries come every five seconds.
    public static final long SUMMARY_GAP = TimeUnit.SECONDS.toNanos(8);
    public static final long IDLE_TIME = TimeUnit.SECONDS.toNanos(120);
}
