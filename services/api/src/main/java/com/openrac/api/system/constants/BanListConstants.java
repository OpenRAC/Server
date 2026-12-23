package com.openrac.api.system.constants;

/**
 * Limits of ban list subscriptions, and how often they are looked at.
 */

public final class BanListConstants {
    public static final int MAX_ISSUER_LENGTH = 64;
    public static final int MAX_URL_LENGTH = 1024;
    public static final int KEY_LENGTH = 64;

    public static final int POLL_SECONDS = 5; // A subscription itself is only due every ten minutes.
}
