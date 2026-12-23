package com.openrac.hub.database;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.database.Database;
import com.openrac.common.database.Sql;
import com.openrac.common.database.stats.PostgresStatsDao;
import com.openrac.common.database.stats.StatsDao;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.PlayerFixture;
import com.openrac.hub.directory.Change;
import com.openrac.hub.directory.Directory;
import com.openrac.hub.social.HomeVault;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.List;

/**
 * Runs the storage of a hub with a real database, and what survives a restart there.
 */

@DisplayName("Postgres Storage")
public class PostgresHubStorageTests extends StorageContract {
    private static final String SCHEMA = "sealed_homes";

    private static Database database;

    /**
     * Opens the test database, or skips every test.
     */

    @BeforeAll
    public static void openDatabase() {
        database = TestDatabase.open();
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
     * @return Storage in the test database.
     */

    @Override
    protected HubStorage getStorage() {
        return new PostgresHubStorage(new Sql(database.getPool()));
    }

    /**
     * @return Stats in the test database.
     */

    @Override
    protected StatsDao getStats() {
        return new PostgresStatsDao(new Sql(database.getPool()));
    }

    @Nested
    @DisplayName("Restart Tests")
    class RestartTests {

        @Test
        @DisplayName("Sealed social state reopens against the same PostgreSQL identity journal")
        public void testSealedHomes() throws GeneralSecurityException {
            Sql main = new Sql(database.getPool());

            main.update("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
            main.update("CREATE SCHEMA " + SCHEMA);

            // Keep the fixture journal independent of the contract's accounts.
            try (Database isolated = TestDatabase.open(SCHEMA, true)) {
                checkRestart(new Sql(isolated.getPool()));
            } finally {
                main.update("DROP SCHEMA " + SCHEMA + " CASCADE");
            }
        }

        /**
         * Writes a home, then opens it with the same key and with another.
         * @param sql An empty database.
         * @throws GeneralSecurityException If a key cannot be created.
         */

        private void checkRestart(Sql sql) throws GeneralSecurityException {
            HubStorage storage = new PostgresHubStorage(sql);
            TestKeys authority = TestKeys.create();
            Directory directory = new Directory(storage, authority);
            List<String> records = PlayerFixture.readRecords();
            Change start = Change.read(records.getFirst());
            ServerKey device = TestKeys.fixture(11, start.value());

            directory.request("apply:" + records.getFirst(), "", 100);
            directory.request("apply:" + records.get(1), "", 100);

            String body = "openrac-social-v1|" + start.root() + "|" + device.publicKey() + "|visible|1|1";
            String update = "home:" + body + "|" + device.sign(body.getBytes(StandardCharsets.UTF_8));

            directory.request(update, "", 100);

            Directory restarted = new Directory(storage, authority);

            Assertions.assertThrows(IllegalArgumentException.class, () -> restarted.request(update, "", 101));
            Assertions.assertEquals(1, sql.queryOne("SELECT COUNT(*) FROM social_home", row -> row.getInt(1)).intValue());

            // Journal verification precedes opening encrypted social data.
            TestKeys other = TestKeys.create();

            Assertions.assertThrows(IllegalArgumentException.class, () -> new Directory(storage, other));
            Assertions.assertThrows(IllegalStateException.class, () -> new HomeVault(storage.getHomes(), other).load());
        }
    }
}
