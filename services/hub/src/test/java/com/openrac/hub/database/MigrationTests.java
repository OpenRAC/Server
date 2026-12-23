package com.openrac.hub.database;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.openrac.common.database.Database;
import com.openrac.common.database.Sql;
import com.openrac.common.database.results.PostgresResultDao;
import com.openrac.common.utils.auth.TestKeys;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Upgrades databases as earlier releases left them, each in a schema of its own.
 */

@DisplayName("Migrations")
public class MigrationTests {
    private static final String SCHEMA = "shared_family";
    private static final String LATEST = "latest";
    private static final Path FILES = Path.of("services/common/src/main/resources/db/migration");

    private static Database database;
    private static Sql sql;

    /**
     * Opens the test database, or skips every test.
     */

    @BeforeAll
    public static void openDatabase() {
        database = TestDatabase.open();
        sql = new Sql(database.getPool());
    }

    /**
     * Closes the pool, if one opened.
     */

    @AfterAll
    public static void closeDatabase() {
        // A skipped run opened nothing.
        if (database != null) database.close();
    }

    /**
     * @param target The last migration to run, or "latest".
     * @return Flyway on the schema of these tests.
     */

    private static Flyway migrateTo(String target) {
        return migrateTo(target, "classpath:db/migration");
    }

    /**
     * @param target The last migration to run, or "latest".
     * @param location Where the migrations are.
     * @return Flyway on the schema of these tests.
     */

    private static Flyway migrateTo(String target, String location) {
        FluentConfiguration config = Flyway.configure().dataSource(database.getPool()).schemas(SCHEMA)
                .locations(location).target(target).cleanDisabled(false);

        // Embedded PostgreSQL multiplexes sessions over one transaction at a time.
        config.getConfigurationExtension(PostgreSQLConfigurationExtension.class).setTransactionalLock(false);
        return config.load();
    }

    /**
     * Fills the schema as an earlier release did.
     * @param release Flyway up to that release.
     */

    private static void install(Flyway release) {
        release.clean();
        release.migrate();
    }

    /**
     * Adds an account without a key that was last seen in the audit.
     */

    private static void addReservation() {
        sql.update("INSERT INTO shared_family.accounts (name, created_at) VALUES ('Reserved', to_timestamp(100))");
        sql.update("""
                INSERT INTO shared_family.admin_audit (happened, actor, action, target, reason, result, client_ip)
                VALUES (200000, '1', 'WEB_LOGIN', '1', '', 'OK', '127.0.0.1')
                """);
    }

    @Nested
    @DisplayName("Reservation Tests")
    class ReservationTests {

        @ParameterizedTest
        @ValueSource(strings = {"68", "69"})
        @DisplayName("V68 and the reservations release both upgrade in order and preserve login times")
        public void testReservations(String target) {
            Flyway previous = migrateTo(target);
            boolean isBackfilled = target.equals("69");

            install(previous);
            addReservation();

            // A newer login must survive upgrading an already backfilled account.
            if (isBackfilled) sql.update("UPDATE shared_family.accounts SET last_login = to_timestamp(300)");

            try (Database upgraded = TestDatabase.open(SCHEMA, true)) {
                Sql current = new Sql(upgraded.getPool());

                Assertions.assertEquals(isBackfilled ? 300 : 200,
                        current.queryOne("SELECT extract(epoch FROM last_login) FROM accounts", row -> row.getInt(1)).intValue());
                Assertions.assertEquals(List.of("69", "70"), current.queryAll("""
                        SELECT version FROM flyway_schema_history WHERE version IN ('69', '70') ORDER BY installed_rank
                        """, row -> row.getString(1)));
                Assertions.assertTrue(new PostgresResultDao(current).findWeights().isEmpty());
            } finally {
                previous.clean();
            }
        }

        @Test
        @DisplayName("A hub with the original V69 weights keeps its masks and gains reservations once")
        public void testWeights(@TempDir Path legacy) throws IOException {
            copyReleasedFiles(legacy);
            install(migrateTo("69", "filesystem:" + legacy));

            UUID match = UUID.randomUUID();

            sql.update("INSERT INTO shared_family.signed_results VALUES (?, ?, 1, ?)", match, "a".repeat(64), new byte[] {1});
            sql.update("INSERT INTO shared_family.result_weights VALUES (?, 42)", match);
            addReservation();

            Flyway latest = migrateTo(LATEST);

            try {
                for (int attempt = 0; attempt < 2; attempt++) checkWeights(match);

                latest.validate();

                Assertions.assertEquals(0, latest.migrate().migrationsExecuted);
            } finally {
                latest.clean();
            }
        }

        /**
         * Copies the migrations as that release had them, so Flyway writes the real history and checksums.
         * @param folder Where they go.
         * @throws IOException If a file cannot be copied.
         */

        private void copyReleasedFiles(Path folder) throws IOException {
            try (Stream<Path> files = Files.list(FILES)) {
                for (Path file : files.toList()) {
                    String name = file.getFileName().toString();

                    // The reservations came later under this number.
                    if (name.equals("V69__idle_reservations.sql")) continue;

                    Files.copy(file, folder.resolve(name.replace("V70__result_weights.sql", "V69__result_weights.sql")));
                }
            }
        }

        /**
         * Starts a hub on the database and looks at what the upgrade kept.
         * @param match The match with a weight.
         */

        private void checkWeights(UUID match) {
            try (Database upgraded = TestDatabase.open(SCHEMA, true)) {
                Sql current = new Sql(upgraded.getPool());

                Assertions.assertEquals(42, new PostgresResultDao(current).findWeights().get(match));
                Assertions.assertEquals(Boolean.TRUE, current.queryOne("SELECT last_login = to_timestamp(200) FROM accounts", row -> row.getBoolean(1)));
                Assertions.assertEquals(List.of("V69__idle_reservations.sql", "V70__result_weights.sql"), current.queryAll("""
                        SELECT script FROM flyway_schema_history WHERE version IN ('69', '70') ORDER BY version
                        """, row -> row.getString(1)));
            }
        }
    }

    @Nested
    @DisplayName("Account Tests")
    class AccountTests {

        @Test
        @DisplayName("A V4 account survives all multiplayer migrations and a second startup")
        public void testFirstRelease() throws GeneralSecurityException {
            install(migrateTo("4"));

            String key = TestKeys.create().publicKey();

            sql.update("INSERT INTO shared_family.accounts (name, player_key) VALUES (?, ?)", "Returning", key);

            Flyway latest = migrateTo(LATEST);

            latest.migrate();
            latest.validate();

            Assertions.assertEquals(0, latest.migrate().migrationsExecuted);
            Assertions.assertEquals(key, sql.queryOne("SELECT player_key FROM shared_family.accounts WHERE name = ?", row -> row.getString(1), "Returning"));
            Assertions.assertThrows(IllegalStateException.class, () -> sql.update("DELETE FROM shared_family.admin_audit WHERE FALSE"));

            latest.clean();
        }

        @Test
        @DisplayName("PAL and NTSC-U stats merge once into the family they share")
        public void testSharedFamily() {
            install(migrateTo("2"));
            addRegionStats();
            migrateTo(LATEST).migrate();

            String read = "SELECT string_agg(concat_ws(' ', account_id, games, wins, kills, deaths, score), ', ' ORDER BY account_id) "
                    + "FROM shared_family.player_stats WHERE family = 'rac3-60-1'";

            Assertions.assertEquals("1 5 3 15 5 150, 2 1 0 2 3 20", readText(read));
            Assertions.assertEquals("4", readText("SELECT count(*) FROM shared_family.player_stats WHERE family <> 'rac3-60-1'"));
            Assertions.assertEquals("8", readText("SELECT stats[1] FROM shared_family.ladder_stats WHERE family = 'rac3-60-1'"));
            Assertions.assertArrayEquals(new byte[] {1},
                    sql.queryOne("SELECT stats FROM shared_family.career_stats WHERE family = 'rac3-60-1'", row -> row.getBytes(1)));

            migrateTo(LATEST).clean();
        }

        /**
         * Adds three players whose stats were kept for each disc's region.
         */

        private void addRegionStats() {
            for (int id = 1; id <= 3; id++) sql.update("INSERT INTO shared_family.accounts (name, password_hash) VALUES (?, 'hash')", "player" + id);

            String totals = "INSERT INTO shared_family.player_stats (account_id, family, games, wins, kills, deaths, score) VALUES (?, ?, ?, ?, ?, ?, ?)";

            sql.update(totals, 1L, "rac3-pal-1", 3, 1, 10, 4, 100L);
            sql.update(totals, 1L, "rac3-ntsc-1", 2, 2, 5, 1, 50L);
            sql.update(totals, 2L, "rac3-ntsc-1", 1, 0, 2, 3, 20L);
            sql.update(totals, 3L, "rac1-60-1", 9, 9, 9, 9, 9L);

            String ladder = "INSERT INTO shared_family.ladder_stats (account_id, family, ladder_type, stats, updated_at) VALUES (1, ?, 1, ARRAY[?], ?::timestamptz)";

            sql.update(ladder, "rac3-pal-1", 7, "2026-01-01");
            sql.update(ladder, "rac3-ntsc-1", 8, "2026-02-01");

            String career = "INSERT INTO shared_family.career_stats (account_id, family, stats, updated_at) VALUES (1, ?, ?, ?::timestamptz)";

            sql.update(career, "rac3-pal-1", new byte[] {1}, "2026-02-01");
            sql.update(career, "rac3-ntsc-1", new byte[] {2}, "2026-01-01");
        }

        /**
         * @param query A query for one value.
         * @return The value as text.
         */

        private String readText(String query) {
            return sql.queryOne(query, row -> row.getString(1));
        }
    }
}
