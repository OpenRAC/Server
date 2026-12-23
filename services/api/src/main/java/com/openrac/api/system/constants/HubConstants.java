package com.openrac.api.system.constants;

import com.openrac.common.system.Environment;

import java.time.Duration;

/**
 * The link to the hub, and how fresh its answers must be.
 */

public final class HubConstants {
    public static final String ADDRESS = Environment.getString("HUB_ADDRESS", "hub.openrac.dev:7177");
    public static final int LOCAL_PORT = Environment.getInt("HUB_PORT", 7177); // The hub beside this service, in all mode.
    public static final boolean LOCAL = Environment.getString("MODE", "").equalsIgnoreCase("all");

    public static final int CONNECT_TIMEOUT_MILLIS = 3000;
    public static final int CONNECT_WAIT_SECONDS = 4;
    public static final int REPLY_TIMEOUT_SECONDS = 5;
    public static final int KEY_LENGTH = 64;

    public static final int POLL_SECONDS = 2;
    public static final long SILENCE = Duration.ofSeconds(15).toMillis(); // Without news for this long the hub counts as down.
    public static final long DIRECTORY_LIFETIME = Duration.ofSeconds(5).toMillis(); // A memory hub's accounts are read again after this.
}
