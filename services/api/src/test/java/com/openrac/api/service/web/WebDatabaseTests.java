package com.openrac.api.service.web;

import com.google.gson.JsonArray;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffGrants;
import com.openrac.api.TestIdentity;
import com.openrac.api.WebTestBase;
import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.Role;
import com.openrac.common.database.Database;
import com.openrac.common.database.Sql;
import com.openrac.common.database.stats.PostgresStatsDao;
import com.openrac.common.net.packets.model.party.GameResult;
import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.database.PostgresHubStorage;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The website over a PostgreSQL database it shares with the hub.
 */

@DisplayName("Website on PostgreSQL")
class WebDatabaseTests extends WebTestBase {
    private static final String URL = System.getenv("TEST_DATABASE_URL");
    private static final String USER = System.getenv().getOrDefault("TEST_DATABASE_USER", "openrac");
    private static final String PASSWORD = System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", "");
    private final String schema = "website_" + UUID.randomUUID().toString().replace("-", "");
    private ServerKey issuer;
    private Database main;
    private Database hub;
    private Sql sql;
    private PostgresHubStorage store;

    /**
     * Gives each test an empty schema of its own.
     * @throws Exception If a key cannot be made.
     */

    @BeforeEach
    void openDatabase() throws Exception {
        Assumptions.assumeTrue(URL != null && !URL.isBlank());
        issuer = TestKeys.create();
        main = new Database(URL, USER, PASSWORD, 2);
        new Sql(main.getPool()).update("CREATE SCHEMA " + schema);
        hub = new Database(getSchemaUrl(), USER, PASSWORD, 2);
        sql = new Sql(hub.getPool());
        restart();
    }

    /**
     * Drops the schema. Without a configured database there is none.
     */

    @AfterEach
    void closeDatabase() {
        // The hub's pool opens after the schema exists.
        if (hub != null) hub.close();

        // A skipped test never connected.
        if (main == null) return;

        new Sql(main.getPool()).update("DROP SCHEMA " + schema + " CASCADE");
        main.close();
    }

    /**
     * Stops the API and the hub directory, and starts both again on the same data.
     */

    private void restart() {
        stop();
        store = new PostgresHubStorage(sql);
        start(new Storage(getSchemaUrl(), USER, PASSWORD), store, issuer);
    }

    /**
     * @return The database's address with this test's schema selected.
     */

    private String getSchemaUrl() {
        return URL + (URL.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }

    @Test
    @DisplayName("PostgreSQL keeps the same website account, key and scoreboard across restart")
    void testDatabaseBinding() {
        long nick = checkBinding();
        restart();
        checkRestart(nick);
        checkDeletion();
        checkExpiry();
    }

    @Test
    @DisplayName("Signed results on PostgreSQL rank and list like the hub's own ladder")
    void testSignedResults() throws Exception {
        register("Nick");
        register("Clank");
        String duel = new TestResults(sql).insertDuel(1, 2, store.getAccounts().find("Clank").id(), store.getAccounts().find("Nick").id(), false);

        JsonArray standings = get("leaderboards/deathmatch").getAsJsonArray("items");
        Assertions.assertEquals(2, standings.size());
        Assertions.assertEquals("Clank", standings.get(0).getAsJsonObject().get("name").getAsString());
        Assertions.assertEquals(100, standings.get(0).getAsJsonObject().get("points").getAsInt());
        Assertions.assertEquals(duel, get("me/matches").getAsJsonArray("items").get(0).getAsJsonObject().get("id").getAsString());
    }

    @Test
    @DisplayName("On PostgreSQL the hub ends the sessions of an account that lost a device")
    void testRemovedDevice() throws Exception {
        register("Nick");
        long nick = store.getAccounts().find("Nick").id();
        StaffGrants.grant(storage, nick, Role.VIEWER);
        bindNick();
        signInByLauncher();
        createStaffSession(nick, true);
        TestIdentity identity = TestIdentity.nick();
        TestKeys second = TestKeys.create();

        identity.link(directory, second, 3, now);
        Assertions.assertEquals(1, countSessions("admin_sessions"));
        get("me");

        identity.revoke(directory, second.publicKey(), 4, now);
        Assertions.assertEquals(0, countSessions("admin_sessions"));
        Assertions.assertEquals(0, countSessions("web_sessions"));
        request(401, "GET", "me", null);

        signInByLauncher();
        createStaffSession(nick, true);
        identity.recover(directory, second.publicKey(), 5, now);
        Assertions.assertEquals(0, countSessions("admin_sessions"));
        Assertions.assertEquals(0, countSessions("web_sessions"));
    }

    /**
     * @param table A table of sessions.
     * @return How many it holds.
     */

    private int countSessions(String table) {
        return sql.queryOne("SELECT count(*) FROM " + table, row -> row.getInt(1));
    }

    /**
     * Registers Nick, moves the name onto a launcher's key and reports one game.
     * @return Nick's account.
     */

    private long checkBinding() {
        register("Nick");
        long account = store.getAccounts().find("Nick").id();
        Assertions.assertNotNull(store.getReservations().findCredential(account));
        bindNick();
        Assertions.assertNull(store.getReservations().findCredential(account));
        Assertions.assertNull(store.getAccounts().find("Nick").passwordHash());
        new PostgresStatsDao(sql).insertGame("LOCAL", "Test", new GameResult("rac3-60-1", "Match", 2, 44, 10, 1,
                List.of(new GameResult.Player(account, "Nick", 0, 1, 2, 4, false))));
        return account;
    }

    /**
     * Reads back what Nick had before the restart.
     * @param account Nick's account.
     */

    private void checkRestart(long account) {
        Assertions.assertTrue(get("me").get("keyBound").getAsBoolean());
        Assertions.assertEquals(account, store.getAccounts().find("Nick").id());
        Assertions.assertEquals(1, get("leaderboards/deathmatch").getAsJsonArray("items").size());
        Assertions.assertEquals(1, get("me/matches").getAsJsonArray("items").size());
        post("login", Map.of("name", "Nick", "password", password));
    }

    /**
     * Renames and deletes River, whose names stay on hold.
     */

    private void checkDeletion() {
        register("River");
        long river = store.getAccounts().find("River").id();
        WebRequest stale = new WebRequest(WebOperation.DELETE, river, 0, "", "River");
        Assertions.assertNotEquals("ok", directory.web(stale, now).result());
        Assertions.assertNotNull(store.getAccounts().find("River"));
        post("me/name", Map.of("name", "RiverTwo"));
        request(200, "DELETE", "me", Map.of("password", password));
        Assertions.assertNull(store.getAccounts().find("RiverTwo"));
        Assertions.assertEquals(1, sql.queryOne("SELECT count(*) FROM web_credentials", row -> row.getInt(1)).intValue());
        Assertions.assertEquals(2, store.getReservations().findHolds().size());
    }

    /**
     * Lets reservations run out. Staff, players with games and banned players keep theirs.
     */

    private void checkExpiry() {
        register("Cedar");
        StaffGrants.grant(storage, store.getAccounts().find("Cedar").id(), Role.VIEWER);
        register("Moss");
        sql.update("INSERT INTO player_stats(account_id, family, games) VALUES (?, 'test', 1)", store.getAccounts().find("Moss").id());
        register("Maple");
        sql.update("INSERT INTO bans(id,target,subject,reason,actor,issued,expires) VALUES ('test','ACCOUNT',?,'test',1,0,1)",
                Long.toString(store.getAccounts().find("Maple").id()));

        address = "192.0.2.32";
        register("Ember");
        Instant deadline = Instant.parse(get("me").get("nameReservedUntil").getAsString());
        directory.expireReservations(deadline.minusMillis(1));
        Assertions.assertNotNull(store.getAccounts().find("Ember"));
        directory.expireReservations(deadline.plusMillis(1));
        Assertions.assertNull(store.getAccounts().find("Ember"));
        Assertions.assertEquals("free", directory.getNameStatus("Ember", "", deadline.getEpochSecond()).getCode());
        request(401, "GET", "me", null);
        for (String saved : List.of("Nick", "Cedar", "Moss", "Maple")) Assertions.assertNotNull(store.getAccounts().find(saved));
    }
}
