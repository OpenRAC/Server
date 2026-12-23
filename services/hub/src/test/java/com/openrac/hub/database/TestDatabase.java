package com.openrac.hub.database;

import org.junit.jupiter.api.Assumptions;

import com.openrac.common.database.Database;

/**
 * The real database some tests need: TEST_DATABASE_URL, TEST_DATABASE_USER and TEST_DATABASE_PASSWORD in the
 * environment.
 */

public final class TestDatabase {
    private static final String URL = System.getenv("TEST_DATABASE_URL");
    private static final String USER = System.getenv().getOrDefault("TEST_DATABASE_USER", "openrac");
    private static final String PASSWORD = System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", "");
    private static final int POOL_SIZE = 2;

    /** Holds static openers only. */

    private TestDatabase() {}

    /**
     * Opens the test database and migrates it. Without one, the calling tests are skipped.
     * @return The database.
     */

    public static Database open() {
        Assumptions.assumeTrue(URL != null && !URL.isBlank(), "TEST_DATABASE_URL is not set.");

        try {
            return new Database(URL, USER, PASSWORD, POOL_SIZE);
        } catch (RuntimeException exception) {
            return Assumptions.abort("No database at " + URL + ": " + exception.getMessage());
        }
    }

    /**
     * Opens one schema of the test database.
     * @param schema The schema, which must exist unless it is migrated.
     * @param migrate Whether to create or upgrade its tables.
     * @return The database, limited to that schema.
     */

    public static Database open(String schema, boolean migrate) {
        return new Database(URL + (URL.contains("?") ? "&" : "?") + "currentSchema=" + schema, USER, PASSWORD, POOL_SIZE, migrate);
    }
}
