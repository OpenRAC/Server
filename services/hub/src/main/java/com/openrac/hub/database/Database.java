package com.openrac.hub.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension;

import com.openrac.utils.logger.Log;

import javax.sql.DataSource;

/**
 * The hub's PostgreSQL connection pool. Opening it brings the schema up to date with the
 * migrations under db/migration before anything reads it.
 */

public class Database implements AutoCloseable {
    private final HikariDataSource pool;

    /**
     * Opens the pool and runs every pending migration.
     * @param url The JDBC URL (jdbc:postgresql://host:5432/openrac).
     * @param user The role the hub logs in as.
     * @param password That role's password.
     * @param size The most connections the pool holds.
     */

    public Database(String url, String user, String password, int size) {
        this(url, user, password, size, true);
    }

    /**
     * @param url PostgreSQL JDBC URL.
     * @param user Database user.
     * @param password Database credential.
     * @param size Maximum connections.
     * @param migrate Only the hub applies schema changes.
     */

    public Database(String url, String user, String password, int size, boolean migrate) {
        HikariConfig config = new HikariConfig();

        config.setJdbcUrl(url);
        config.setUsername(user);
        config.setPassword(password);
        config.setMaximumPoolSize(size);
        config.setMinimumIdle(Math.min(2, size));
        config.setPoolName("openrac-hub");

        // Fail a login fast rather than queue it behind a dead database.
        config.setConnectionTimeout(5_000);
        config.setValidationTimeout(3_000);
        config.setIdleTimeout(600_000);
        config.setMaxLifetime(1_800_000);
        config.setKeepaliveTime(30_000);

        pool = new HikariDataSource(config);

        if (!migrate) return;

        FluentConfiguration migrations = Flyway.configure().dataSource(pool).locations("classpath:db/migration");
        // Multiplexed PostgreSQL cannot run migrations under another session's transaction.
        if ("false".equalsIgnoreCase(System.getenv("FLYWAY_POSTGRESQL_TRANSACTIONAL_LOCK")))
            migrations.getConfigurationExtension(PostgreSQLConfigurationExtension.class).setTransactionalLock(false);

        try {
            // Only a hub that installed weights first needs the intervening reservation migration.
            if (weightsBeforeReservations(new Sql(pool))) migrations.outOfOrder(true);
            int applied = migrations.load().migrate().migrationsExecuted;
            Log.notice("Connected to PostgreSQL, " + applied + " migrations applied.");
        } catch (RuntimeException failure) {
            pool.close();
            throw failure;
        }
    }

    /**
     * Two releases used V69. Preserve the original weights checksum, installation time and rank.
     * Recognize the renumbered row too, in case startup stopped before Flyway could apply reservations.
     */

    private static boolean weightsBeforeReservations(Sql sql) {
        // Fresh installations have no Flyway history.
        if (!sql.queryOne("SELECT to_regclass('flyway_schema_history') IS NOT NULL", row -> row.getBoolean(1))) return false;

        // Only the unmodified weights script can move. Flyway validates everything else.
        sql.update("""
                UPDATE flyway_schema_history SET version = '70', script = 'V70__result_weights.sql'
                WHERE version = '69' AND script = 'V69__result_weights.sql' AND description = 'result weights'
                  AND type = 'SQL' AND success AND checksum = 268451612
                  AND NOT EXISTS (SELECT 1 FROM flyway_schema_history WHERE version = '70')
                """);
        return sql.queryOne("""
                SELECT EXISTS (SELECT 1 FROM flyway_schema_history WHERE version = '70' AND success
                    AND script = 'V70__result_weights.sql' AND checksum = 268451612)
                  AND NOT EXISTS (SELECT 1 FROM flyway_schema_history WHERE version = '69')
                """, row -> row.getBoolean(1));
    }

    /**
     * Closes every pooled connection.
     */

    @Override
    public void close() {
        pool.close();
    }

    /**
     * @return The pool, for the stores that query it.
     */

    public DataSource getPool() {
        return pool;
    }
}
