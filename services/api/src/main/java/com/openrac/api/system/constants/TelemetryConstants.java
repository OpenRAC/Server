package com.openrac.api.system.constants;

import com.openrac.common.system.Environment;

import java.time.Duration;

/**
 * How long measurements are kept, and what counts as suspicious.
 */

public final class TelemetryConstants {
    public static final int RETENTION_DAYS = Environment.getInt("TELEMETRY_RETENTION_DAYS", 90);
    public static final int MAX_RETENTION_DAYS = 3650;

    public static final long MINUTE = Duration.ofMinutes(1).toMillis();
    public static final long DAY = Duration.ofDays(1).toMillis();

    public static final long REFUSAL_WINDOW = Duration.ofMinutes(5).toMillis();
    public static final int REFUSAL_LIMIT = 5; // Refusals within the window that raise a suspicion.

    public static final String INTEGRITY_SOURCE = "SERVER_INTEGRITY"; // Names the server's own checks among the flags.
    public static final double GUEST_WEIGHT = 0.25; // A guest cannot earn a reputation.
    public static final int MAX_VERDICT_LENGTH = 16;
    public static final int MAPS_PER_OVERLAY = 10; // Two overlays number the same maps ten apart.
}
