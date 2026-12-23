package com.openrac.common.system.constants;

import com.openrac.common.system.Environment;

import java.time.Duration;

/**
 * Limits of signed ban lists, how often subscriptions are refreshed, and what the official network demands
 * of its regions.
 */

public final class SubscriptionConstants {
    public static final int MAX_DOCUMENT_BYTES = 1 << 20;
    public static final int MAX_ENTRIES = 256;
    public static final int MAX_TEXT_LENGTH = 512; // A reason or appeal instructions.
    public static final long MAX_TIME = 253_402_300_799L; // The last second of the year 9999.

    public static final int MAX_SUBSCRIPTIONS = 8; // At most 2,048 decisions, each by root and by number.
    public static final int MAX_URL_LENGTH = 1024;
    public static final int MAX_POLICY_URL_LENGTH = 512;
    public static final int MAX_CLAIM_LENGTH = 2048;
    public static final int CLAIM_FIELDS = 3; // Issuer, key and deadline.
    public static final int UNREACHABLE = 0; // In place of an HTTP status.

    public static final long REFRESH_INTERVAL = Duration.ofMinutes(10).toMillis();
    public static final long FRESH_WINDOW = 2 * REFRESH_INTERVAL; // One missed refresh hides nothing.
    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    public static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    /** Holds values only. */

    private SubscriptionConstants() {}

    /**
     * @return Whether this is the official network's hub, which lists only regions with approved ban lists.
     */

    public static boolean isOfficialHub() {
        return Environment.getBoolean("OFFICIAL_HUB", false);
    }

    /**
     * @return The approved deletion policies, as comma separated host:port=url pairs.
     */

    public static String getDeletionPolicies() {
        return Environment.getString("OFFICIAL_DELETION_POLICIES", "");
    }

    /**
     * @return The approved ban lists, as comma separated issuer=key pairs.
     */

    public static String getAuthorities() {
        return Environment.getString("BAN_LIST_AUTHORITIES", "");
    }
}
