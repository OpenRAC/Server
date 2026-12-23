package com.openrac.hub.system.constants;

import com.openrac.common.system.Environment;

/**
 * The hub's threads for blocking work, and how often its upkeep runs.
 */

public class WorkerConstants {
    public static final int ACCOUNT_THREADS = Environment.getInt("ACCOUNT_THREADS", 4); // Hashing and database work.

    // The first run and the pause between two.
    public static final int SWEEP_SECONDS = 1; // Silent servers.
    public static final int REPLICATION_DELAY_SECONDS = 5; // Homes some mirror is behind on.
    public static final int REPLICATION_SECONDS = 30;
    public static final int EXPIRY_DELAY_SECONDS = 1; // Idle website names.
    public static final int EXPIRY_SECONDS = 60;
    public static final int EXPORT_SECONDS = 3_600; // The public name archive.
}
