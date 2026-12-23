package com.openrac.hub;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.TestKeys;
import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.accounts.identity.Directory;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.identity.ServerKey;
import com.openrac.hub.accounts.identity.RecoveryWait;
import com.openrac.hub.indexer.Ingest;
import com.openrac.hub.indexer.TrustPolicy;
import com.openrac.results.SignedResult;
import com.openrac.results.SignedResult.Row;
import com.openrac.results.SignedResult.Score;
import com.openrac.results.SignedResult.Seat;
import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.AccountStore;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.accounts.PostgresAccountStore;
import com.openrac.hub.database.Database;
import com.openrac.hub.database.Sql;
import com.openrac.hub.stats.MemoryStatsStore;
import com.openrac.hub.stats.PostgresStatsStore;
import com.openrac.hub.stats.StatsController;
import com.openrac.hub.stats.StatsStore;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.GameResult;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.AccountPacket;
import com.openrac.net.packets.out.HubPacket;
import com.openrac.net.packets.out.StatsPacket;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Runs the PostgreSQL stores against a real database: TEST_DATABASE_URL, TEST_DATABASE_USER and
 * TEST_DATABASE_PASSWORD in the environment. Skipped when they are unset or nothing answers.
 */

@DisplayName("Postgres Store")
public class PostgresStoreTests {
    private static Database database;
    private static PostgresAccountStore store;
    private static PostgresStatsStore stats;

    /**
     * Opens the test database and migrates it, or skips every test.
     */

    @BeforeAll
    public static void open() {
        String url = System.getenv("TEST_DATABASE_URL");

        Assumptions.assumeTrue(url != null && !url.isBlank(), "TEST_DATABASE_URL is not set.");

        try {
            database = new Database(url, System.getenv().getOrDefault("TEST_DATABASE_USER", "openrac"),
                    System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", ""), 2);
        } catch (RuntimeException exception) {
            Assumptions.abort("No database at " + url + ": " + exception.getMessage());
        }

        Sql sql = new Sql(database.getPool());

        store = new PostgresAccountStore(sql);
        stats = new PostgresStatsStore(sql);
    }

    /**
     * Closes the pool, if one opened.
     */

    @AfterAll
    public static void close() {
        // A skipped run opened nothing.
        if (database != null) database.close();
    }

    /** Exercise BYTEA, unique match ids and durable deletion independently of legacy ladder rows. */
    @Test
    @DisplayName("Signed results survive rebuild and deletion")
    public void testSignedResultsSurviveRebuildAndDeletion() throws Exception {
        String schema = "results_" + UUID.randomUUID().toString().replace("-", "");
        String url = System.getenv("TEST_DATABASE_URL");
        Sql main = new Sql(database.getPool());
        main.update("CREATE SCHEMA " + schema);
        try (Database isolated = new Database(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema,
                System.getenv().getOrDefault("TEST_DATABASE_USER", "openrac"), System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", ""), 2)) {
            Sql sql = new Sql(isolated.getPool());
            TestKeys key = TestKeys.create();
            TrustPolicy policy = new TrustPolicy(key.publicKey());
            String a = "01".repeat(32), b = "02".repeat(32);
            long now = System.currentTimeMillis();
            SignedResult.Match match = new SignedResult.Match(UUID.randomUUID(), key.publicKey(), 41, 2, 0, true, 0,
                    now - 60_000, now, List.of(new SignedResult.Host(0, 0)), 1, 0, 0, -1, List.of(
                    new Row(new Seat(0, 0, 0, -1, 1, a), 55_000, Opcodes.Participation.PRESENT, Score.ZERO),
                    new Row(new Seat(1, 1, 0, -1, 2, b), 55_000, Opcodes.Participation.PRESENT, Score.ZERO)));
            byte[] bytes = new SignedResult(match, key.sign(match.body())).bytes();
            java.util.function.Function<String, Profile> profiles = root -> new Profile(root, 1, root.equals(a) ? 1 : 2,
                    Set.of(), "Player", "", "", 0, 0, false, RecoveryWait.empty);
            Assertions.assertEquals(Opcodes.Receipt.STORED, new Ingest(sql, policy, profiles).accept(bytes, 0, now));
            Ingest recovered = new Ingest(sql, policy, profiles);
            Assertions.assertEquals(40, recovered.rank(1).points());
            Assertions.assertEquals(Opcodes.Receipt.DUPLICATE, recovered.accept(bytes, 1, now));
            Assertions.assertEquals(Opcodes.Receipt.DUPLICATE, recovered.accept(bytes, 1, now + 1));
            SignedResult.Match other = new SignedResult.Match(match.id(), match.issuer(), 42, match.mode(), match.rules(), true, 0,
                    match.start(), now, match.hosts(), 1, 0, 0, -1, match.roster());
            Assertions.assertEquals(Opcodes.Receipt.CONFLICT, recovered.accept(new SignedResult(other, key.sign(other.body())).bytes(), 0, now));
            Assertions.assertEquals(3, (int) sql.queryOne("SELECT COUNT(*) FROM result_receipts", r -> r.getInt(1)));
            Assertions.assertEquals(4, (int) sql.queryOne("SELECT SUM(deliveries) FROM result_receipts", r -> r.getInt(1)));
            recovered.delete(2);
            Assertions.assertEquals(0, (int) sql.queryOne("SELECT COUNT(*) FROM result_receipts", r -> r.getInt(1)));
            Assertions.assertEquals(Opcodes.Receipt.DELETED, new Ingest(sql, policy, profiles).accept(bytes, 1, now));
            Assertions.assertEquals(0, (int) sql.queryOne("SELECT COUNT(*) FROM verified_rankings", r -> r.getInt(1)));
            Assertions.assertEquals(0, (int) sql.queryOne("SELECT COUNT(*) FROM signed_results", r -> r.getInt(1)));
        } finally {
            main.update("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @Nested
    @DisplayName("Postgres Store Tests")
    class PostgresTests extends StoreContract {

        /**
         * @return The PostgreSQL account store.
         */

        @Override
        protected AccountStore getAccounts() {
            return store;
        }

        /**
         * @return The PostgreSQL stats store.
         */

        @Override
        protected StatsStore getStats() {
            return stats;
        }
    }

    @Nested
    @DisplayName("Shared Family Migration Tests")
    class MigrationTests {
        private static final String SCHEMA = "shared_family";

        /**
         * @param target The last migration to run, or "latest".
         * @return Flyway on a schema of its own.
         */

        private Flyway migrateTo(String target) {
            return migrateTo(target, "classpath:db/migration");
        }

        private Flyway migrateTo(String target, String location) {
            FluentConfiguration config = Flyway.configure().dataSource(database.getPool()).schemas(SCHEMA)
                    .locations(location).target(target).cleanDisabled(false);
            // Embedded PostgreSQL multiplexes sessions over one transaction at a time.
            config.getConfigurationExtension(PostgreSQLConfigurationExtension.class).setTransactionalLock(false);
            return config.load();
        }

        private Database openSchema(boolean migrate) {
            String url = System.getenv("TEST_DATABASE_URL");
            String separator = url.contains("?") ? "&" : "?";
            return new Database(url + separator + "currentSchema=" + SCHEMA, System.getenv().getOrDefault("TEST_DATABASE_USER", "openrac"),
                    System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", ""), 2, migrate);
        }

        @Test
        @DisplayName("V68 and the reservations release both upgrade in order and preserve login times")
        void reservationUpgrade() {
            for (String target : List.of("68", "69")) {
                Flyway previous = migrateTo(target);
                previous.clean();
                previous.migrate();
                Sql sql = new Sql(database.getPool());
                sql.update("INSERT INTO shared_family.accounts (name, created_at) VALUES ('Reserved', to_timestamp(100))");
                sql.update("""
                        INSERT INTO shared_family.admin_audit (happened, actor, action, target, reason, result, client_ip)
                        VALUES (200000, '1', 'WEB_LOGIN', '1', '', 'OK', '127.0.0.1')
                        """);
                // A newer login must survive upgrading an already backfilled account.
                if (target.equals("69")) sql.update("UPDATE shared_family.accounts SET last_login = to_timestamp(300)");

                try (Database upgraded = openSchema(true)) {
                    Sql current = new Sql(upgraded.getPool());
                    Assertions.assertEquals(target.equals("69") ? 300 : 200,
                            current.queryOne("SELECT extract(epoch FROM last_login) FROM accounts", row -> row.getInt(1)).intValue());
                    Assertions.assertEquals(List.of("69", "70"), current.queryAll("""
                            SELECT version FROM flyway_schema_history WHERE version IN ('69', '70') ORDER BY installed_rank
                            """, row -> row.getString(1)));
                    Assertions.assertTrue(Ingest.weights(current).isEmpty());
                } finally {
                    previous.clean();
                }
            }
        }

        @Test
        @DisplayName("A hub with the original V69 weights keeps its masks and gains reservations once")
        void weightsUpgrade(@TempDir Path legacy) throws Exception {
            // Run the released files through Flyway to generate genuine history and checksums.
            try (java.util.stream.Stream<Path> files = Files.list(Path.of("services/hub/src/main/resources/db/migration"))) {
                for (Path file : files.toList()) {
                    String name = file.getFileName().toString();
                    if (name.equals("V69__idle_reservations.sql")) continue;
                    Files.copy(file, legacy.resolve(name.replace("V70__result_weights.sql", "V69__result_weights.sql")));
                }
            }
            Flyway previous = migrateTo("69", "filesystem:" + legacy);
            previous.clean();
            previous.migrate();
            UUID match = UUID.randomUUID();
            Sql sql = new Sql(database.getPool());
            sql.update("INSERT INTO shared_family.signed_results VALUES (?, ?, 1, ?)", match, "a".repeat(64), new byte[]{1});
            sql.update("INSERT INTO shared_family.result_weights VALUES (?, 42)", match);
            sql.update("INSERT INTO shared_family.accounts (name, created_at) VALUES ('Reserved', to_timestamp(100))");
            sql.update("""
                    INSERT INTO shared_family.admin_audit (happened, actor, action, target, reason, result, client_ip)
                    VALUES (200000, '1', 'WEB_LOGIN', '1', '', 'OK', '127.0.0.1')
                    """);
            Flyway latest = migrateTo("latest");
            try {
                for (int attempt = 0; attempt < 2; attempt++) {
                    try (Database upgraded = openSchema(true)) {
                        Sql current = new Sql(upgraded.getPool());
                        Assertions.assertEquals(42, Ingest.weights(current).get(match).intValue());
                        Assertions.assertEquals(Boolean.TRUE, current.queryOne("SELECT last_login = to_timestamp(200) FROM accounts", row -> row.getBoolean(1)));
                        Assertions.assertEquals(List.of("V69__idle_reservations.sql", "V70__result_weights.sql"), current.queryAll("""
                                SELECT script FROM flyway_schema_history WHERE version IN ('69', '70') ORDER BY version
                                """, row -> row.getString(1)));
                    }
                }
                latest.validate();
                Assertions.assertEquals(0, latest.migrate().migrationsExecuted);
            } finally {
                latest.clean();
            }
        }

        @Test
        @DisplayName("A V4 account survives all multiplayer migrations and a second startup")
        public void testMasterUpgrade() throws Exception {
            Flyway master = migrateTo("4");
            master.clean();
            master.migrate();
            Sql sql = new Sql(database.getPool());
            String key = TestKeys.create().publicKey();
            sql.update("INSERT INTO shared_family.accounts (name, player_key) VALUES (?, ?)", "Returning", key);

            Flyway latest = migrateTo("latest");
            latest.migrate();
            latest.validate();
            Assertions.assertEquals(0, latest.migrate().migrationsExecuted);
            Assertions.assertEquals(key, sql.queryOne("SELECT player_key FROM shared_family.accounts WHERE name = ?", row -> row.getString(1), "Returning"));
            Assertions.assertThrows(IllegalStateException.class, () -> sql.update("DELETE FROM shared_family.admin_audit WHERE FALSE"));
            latest.clean();
        }

        @Test
        @DisplayName("Sealed social state reopens against the same PostgreSQL identity journal")
        public void testSocialHomeRestart() throws Exception {
            Flyway isolated = migrateTo("latest");
            isolated.clean();
            isolated.migrate();
            // Keep the fixture journal independent of real store contract accounts.
            try (Database connection = openSchema(false)) {
                Sql sql = new Sql(connection.getPool());
                PostgresAccountStore accounts = new PostgresAccountStore(sql);
                TestKeys authority = TestKeys.create();
                Directory directory = new Directory(accounts, authority);
                List<String> records = new String(getClass().getResourceAsStream("/public-records.txt").readAllBytes(), StandardCharsets.UTF_8).lines().toList();
                Change start = Change.read(records.getFirst());
                ServerKey device = TestKeys.fixture(11, start.value());
                directory.request("apply:" + records.getFirst(), "", 100);
                directory.request("apply:" + records.get(1), "", 100);
                String body = "openrac-social-v1|" + start.root() + "|" + device.publicKey() + "|visible|1|1";
                String update = "home:" + body + "|" + device.sign(body.getBytes(StandardCharsets.UTF_8));
                directory.request(update, "", 100);

                Directory restarted = new Directory(accounts, authority);
                Assertions.assertThrows(IllegalArgumentException.class, () -> restarted.request(update, "", 101));
                Assertions.assertEquals(1, sql.queryOne("SELECT COUNT(*) FROM social_home", row -> row.getInt(1)).intValue());
                // Journal verification precedes opening encrypted social data.
                TestKeys other = TestKeys.create();
                Assertions.assertThrows(IllegalArgumentException.class, () -> new Directory(accounts, other));
                Assertions.assertThrows(IllegalStateException.class, () -> accounts.homes().load(other, (slot, value) -> Assertions.fail()));
            } finally {
                isolated.clean();
            }
        }

        @Test
        @DisplayName("PAL and NTSC-U stats merge once into the family they share")
        public void testSharedFamily() {
            migrateTo("2").clean();
            migrateTo("2").migrate();

            Sql sql = new Sql(database.getPool());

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

            migrateTo("latest").migrate();

            String read = "SELECT string_agg(concat_ws(' ', account_id, games, wins, kills, deaths, score), ', ' ORDER BY account_id) "
                    + "FROM shared_family.player_stats WHERE family = 'rac3-60-1'";

            Assertions.assertEquals("1 5 3 15 5 150, 2 1 0 2 3 20", sql.queryOne(read, row -> row.getString(1)));
            Assertions.assertEquals("4", sql.queryOne("SELECT count(*) FROM shared_family.player_stats WHERE family <> 'rac3-60-1'", row -> row.getString(1)));
            Assertions.assertEquals("8", sql.queryOne("SELECT stats[1] FROM shared_family.ladder_stats WHERE family = 'rac3-60-1'", row -> row.getString(1)));
            Assertions.assertArrayEquals(new byte[] {1}, sql.queryOne("SELECT stats FROM shared_family.career_stats WHERE family = 'rac3-60-1'", row -> row.getBytes(1)));

            migrateTo("latest").clean();
        }
    }

    @Nested
    @DisplayName("Postgres Login Tests")
    class LoginTests {
        private final List<Peer> peers = new ArrayList<>();

        /**
         * Points the hub at the database, worked on the calling thread.
         */

        @BeforeEach
        public void useDatabase() {
            AccountController.setStore(store);
            StatsController.setStore(stats);
            Background.setExecutor(Runnable::run);
        }

        /**
         * Closes every peer and puts the memory stores back.
         */

        @AfterEach
        public void useMemory() {
            for (Peer peer : peers) peer.channel.close();

            AccountController.setStore(new MemoryAccountStore());
            StatsController.setStore(new MemoryStatsStore());
        }

        /**
         * @return A new connection to the hub.
         */

        private Peer connect() {
            Peer peer = new Peer();

            peers.add(peer);

            return peer;
        }

        /**
         * Says hello and logs in on a new connection.
         * @param name The account name.
         * @param password The password.
         * @return The LOGGED_IN payload after its opcode.
         */

        private InputBuffer login(String name, String password) {
            return login(connect(), name, password);
        }

        /**
         * Says hello and logs in.
         * @param peer The connection to log in on.
         * @param name The account name.
         * @param password The password.
         * @return The LOGGED_IN payload after its opcode.
         */

        private InputBuffer login(Peer peer, String name, String password) {
            peer.hello(name);
            peer.send(new AccountPacket(name, password));

            InputBuffer payload = peer.receive(Packets.ACCOUNT);

            Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(payload.readUnsignedByte()));

            return payload;
        }

        @Test
        @DisplayName("A first login registers in the database, and a game server verifies its token")
        public void testLoginAndVerify() {
            String name = "D" + UUID.randomUUID().toString().substring(0, 8);
            InputBuffer first = login(name, "lombax");
            long id = first.readLong();

            first.readString();

            String token = first.readString();

            Assertions.assertEquals(1, first.readUnsignedByte());
            Assertions.assertEquals(id, store.find(name).id());

            InputBuffer again = login(name.toLowerCase(), "lombax");

            Assertions.assertEquals(id, again.readLong());

            Peer server = connect();

            server.register("US", 7800);
            server.send(new HubPacket(7, token));

            InputBuffer verified = server.receiveHub(Opcodes.Hub.VERIFIED);

            Assertions.assertEquals(7, verified.readInt());
            Assertions.assertEquals(id, verified.readLong());
            Assertions.assertEquals(name, verified.readString());
        }

        @Test
        @DisplayName("A wrong password is refused against the stored hash")
        public void testWrongPassword() {
            String name = "W" + UUID.randomUUID().toString().substring(0, 8);

            login(name, "lombax");

            Peer thief = connect();

            thief.hello("Nefarious");
            thief.send(new AccountPacket(name, "robots"));

            Assertions.assertEquals(Opcodes.Error.WRONG_PASSWORD, thief.receiveError());
        }

        @Test
        @DisplayName("A game result a server reports reaches the database's totals")
        public void testResult() {
            String name = "R" + UUID.randomUUID().toString().substring(0, 8);
            Peer player = connect();
            long id = login(player, name, "lombax").readLong();
            Peer server = connect();

            server.register("DE", 7801);

            GameResult.Player winner = new GameResult.Player(id, name, 0, 7, 1, 700, true);

            server.send(new HubPacket(Opcodes.Hub.RESULT, new GameResult("rac3-pal-1", "Siege", 2, 41, 600, 0, List.of(winner)).serialize()));

            OutputBuffer request = new OutputBuffer();

            request.writeString("rac3-pal-1");
            request.writeLong(id);
            player.send(new StatsPacket(Opcodes.Stats.TOTALS, request));

            InputBuffer totals = player.receive(Packets.STATS);

            Assertions.assertEquals(Opcodes.Stats.TOTALS, Opcodes.Stats.get(totals.readUnsignedByte()));
            Assertions.assertEquals(id, totals.readLong());
            Assertions.assertEquals("rac3-pal-1", totals.readString());
            Assertions.assertEquals(new StatsStore.Totals(1, 1, 7, 1, 700), stats.getTotals(id, "rac3-pal-1"));
        }
    }
}
