package com.openrac.server.system.constants;

/**
 * The markers players place on the map for their team.
 */

public class MarkerConstants {
    public static final int MAX_MARKERS = 3; // Live ones per player.
    public static final long LIFETIME_NANOS = 6_000_000_000L;
    public static final long COOLDOWN_NANOS = 1_000_000_000L; // Between one player's new markers.
    public static final int SAME_SPOT = 32; // One world unit, which covers rounding edges.

    // Requests per connection, malformed ones and repeated cancels included.
    public static final int MARKER_BURST = 12;
    public static final int MARKERS_PER_SECOND = 6;
}
