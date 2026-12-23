package com.openrac.common.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension;

import com.openrac.common.database.migrations.MigrationDao;
import com.openrac.common.system.constants.DatabaseConstants;
import com.openrac.common.utils.logger.Log;

import javax.sql.DataSource;

/**
 * The PostgreSQL connection pool. When the hub opens it, the schema is brought up to date with the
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
     * Opens the pool.
     * @param url The JDBC URL (jdbc:postgresql://host:5432/openrac).
     * @param user The role the service logs in as.
     * @param password That role's password.
     * @param size The most connections the pool holds.
     * @param migrate Whether to run pending migrations. Only the hub changes the schema.
     */

    public Database(String url, String user, String password, int size, boolean migrate) {
        pool = new HikariDataSource(configure(url, user, password, size));

        // The API reads the schema the hub maintains.
        if (!migrate) return;

        try {
            Log.notice("Connected to PostgreSQL, " + migrate() + " migrations applied.");
        } catch (RuntimeException exception) {
            pool.close();
            throw exception;
        }
    }

    /**
     * @param url The JDBC URL.
     * @param user The role to log in as.
     * @param password That role's password.
     * @param size The most connections the pool holds.
     * @return The pool's settings.
     */

    private static HikariConfig configure(String url, String user, String password, int size) {
        HikariConfig config = new HikariConfig();

        config.setJdbcUrl(url);
        config.setUsername(user);
        config.setPassword(password);
        config.setMaximumPoolSize(size);
        config.setMinimumIdle(Math.min(DatabaseConstants.MIN_IDLE_CONNECTIONS, size));
        config.setPoolName(DatabaseConstants.POOL_NAME);
        config.setConnectionTimeout(DatabaseConstants.CONNECTION_TIMEOUT_MS);
        config.setValidationTimeout(DatabaseConstants.VALIDATION_TIMEOUT_MS);
        config.setIdleTimeout(DatabaseConstants.IDLE_TIMEOUT_MS);
        config.setMaxLifetime(DatabaseConstants.MAX_LIFETIME_MS);
        config.setKeepaliveTime(DatabaseConstants.KEEPALIVE_MS);

        return config;
    }

    /**
     * Applies every pending migration.
     * @return How many ran.
     */

    private int migrate() {
        FluentConfiguration migrations = Flyway.configure().dataSource(pool).locations(DatabaseConstants.MIGRATIONS);
        MigrationDao history = new MigrationDao(new Sql(pool));

        // Multiplexed PostgreSQL cannot run migrations under another session's transaction.
        if (!DatabaseConstants.isTransactionalLock())
            migrations.getConfigurationExtension(PostgreSQLConfigurationExtension.class).setTransactionalLock(false);

        // An existing database may have installed the two in the wrong order.
        if (history.hasHistory()) {
            history.renumberWeights();

            // Only a hub that installed weights first needs the intervening migration.
            if (history.isMissingReservations()) migrations.outOfOrder(true);
        }

        return migrations.load().migrate().migrationsExecuted;
    }

    /**
     * Closes every pooled connection.
     */

    @Override
    public void close() {
        pool.close();
    }

    /**
     * @return The pool, for the runner the Daos share.
     */

    public DataSource getPool() {
        return pool;
    }
}
