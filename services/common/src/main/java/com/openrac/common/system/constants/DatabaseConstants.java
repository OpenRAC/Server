package com.openrac.common.system.constants;

import com.openrac.common.system.Environment;

/**
 * Where PostgreSQL is and how its pool behaves, for every service that opens one.
 */

public class DatabaseConstants {
    public static final String URL = Environment.getString("DATABASE_URL", ""); // Empty: everything stays in memory.
    public static final String USER = Environment.getString("DATABASE_USER", "openrac");
    public static final String PASSWORD = Environment.getString("DATABASE_PASSWORD", "");

    public static final String POOL_NAME = "openrac-hub";
    public static final int POOL_SIZE = Environment.getInt("DATABASE_POOL_SIZE", 8);
    public static final int MIN_IDLE_CONNECTIONS = 2;

    // Fail a login fast rather than queue it behind a dead database.
    public static final long CONNECTION_TIMEOUT_MS = 5_000;
    public static final long VALIDATION_TIMEOUT_MS = 3_000;
    public static final long IDLE_TIMEOUT_MS = 600_000;
    public static final long MAX_LIFETIME_MS = 1_800_000;
    public static final long KEEPALIVE_MS = 30_000;

    public static final int ANY = -1; // In a filter: every map, or every mode.

    public static final String MIGRATIONS = "classpath:db/migration";

    /**
     * Read from the process on purpose: Flyway owns this setting's name.
     * @return Whether migrations hold their lock inside a transaction.
     */

    public static boolean isTransactionalLock() {
        return !"false".equalsIgnoreCase(System.getenv("FLYWAY_POSTGRESQL_TRANSACTIONAL_LOCK"));
    }
}
