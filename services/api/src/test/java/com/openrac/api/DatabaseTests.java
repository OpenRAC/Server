package com.openrac.api;

import at.favre.lib.crypto.bcrypt.BCrypt;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.fairplay.Evidence;
import com.openrac.hub.accounts.Account;
import com.openrac.hub.accounts.PostgresAccountStore;
import com.openrac.hub.database.Database;
import com.openrac.hub.database.Sql;
import com.openrac.hub.stats.PostgresStatsStore;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.GameResult;
import com.openrac.results.SignedResult;

import java.security.KeyPairGenerator;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Exercises the same API SQL against the hub's real Flyway schema. */

@DisplayName("PostgreSQL administration")
class DatabaseTests {
    @Nested
    @DisplayName("PostgreSQL persistence")
    class PersistenceTests {
        @Test
        @DisplayName("Enrollment survives restart, history joins scoreboards, and the audit rejects modification")
        void testPersistence() throws Exception {
            String url = System.getenv("TEST_DATABASE_URL");
            Assumptions.assumeTrue(url != null && !url.isBlank());
            String user = System.getenv().getOrDefault("TEST_DATABASE_USER", "openrac");
            String pass = System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", "");
            ServerKey key = new ServerKey.Jdk(KeyPairGenerator.getInstance("Ed25519").generateKeyPair());
            String username = UUID.randomUUID().toString().substring(0, 15);
            String password = Factors.token().substring(0, 28);
            long id;
            long subject;
            String authorization;
            try (Database database = new Database(url, user, pass, 2)) {
                Sql sql = new Sql(database.getPool());
                Account account = new PostgresAccountStore(sql).create(username, BCrypt.withDefaults().hashToString(4, password.toCharArray()));
                id = account.id();
                // An operator cannot sanction their own account.
                subject = new PostgresAccountStore(sql).create(UUID.randomUUID().toString().substring(0, 15),
                        BCrypt.withDefaults().hashToString(4, password.toCharArray())).id();
                Operators.change(sql, null, id, Role.OWNER, null);
                PostgresStatsStore stats = new PostgresStatsStore(sql);
                stats.recordGame("LOCAL", "Test", new GameResult("rac3-60-1", "Game", 2, 44, 75, 1,
                        List.of(new GameResult.Player(id, username, 1, 1, 0, 20, true))));
                stats.writeLadder(account, "rac3-60-1", 1, new int[]{20});
            }

            try (Storage storage = new Storage(url, user, pass)) {
                Router router = new Router(storage, key, new Link(), Clock.systemUTC());
                JsonObject login = post(router, "", "auth/login", Map.of("username", username, "password", password));
                JsonObject result = post(router, "", "auth/totp/setup", Map.of("challenge", login.get("challenge").getAsString(),
                        "code", Factors.code(ApiTests.seed(login), System.currentTimeMillis() / 30_000)));
                authorization = "Bearer " + result.get("token").getAsString();
            }
            try (Storage storage = new Storage(url, user, pass)) {
                Router router = new Router(storage, key, new Link(), Clock.systemUTC());
                router.live.poll();
                Assertions.assertTrue(router.live.online());
                // Exercise the Flyway columns, trust aggregation, row lock and review on PostgreSQL.
                long now = System.currentTimeMillis();
                byte[] sample = new byte[20];
                sample[13] = 2;
                Evidence evidence = new Evidence(2, 0, 44, 2, id, 10, 2, 0, java.util.Base64.getEncoder().encodeToString(sample));
                UUID matchId = UUID.randomUUID();
                Admin.Event claim = new Admin.Event(Admin.Kind.SUSPICIOUS, "ABCDEF", subject, 11, "DISPLACEMENT", Evidence.CLAIM, 1, 0, now, null, evidence, matchId);
                new Analytics(storage).sample(new Admin.Snapshot("test", List.of(), List.of(), List.of(new Admin.Entry(1, 3, claim))), now);
                Router.Response flags = router.handle("GET", "/v1/fairplay/flags?server=3", "127.0.0.1", authorization, false, "");
                Assertions.assertEquals(200, flags.status());
                long flag = JsonParser.parseString(flags.body()).getAsJsonObject().getAsJsonArray("items").get(0).getAsJsonObject().get("id").getAsLong();
                String incident = "/v1/fairplay/flags/" + flag;
                String pathToEvidence = incident + "/evidence";
                Assertions.assertFalse(evidence(router, authorization, pathToEvidence).has("signedResult"));

                SignedResult.Match match = new SignedResult.Match(matchId, key.publicKey(), 44, 2, 0, true, 0, now - 60_000, now,
                        List.of(new SignedResult.Host(0, 0)), 1, 0, 0, -1, List.of(
                        new SignedResult.Row(new SignedResult.Seat(0, 0, 0, -1, subject, key.publicKey()), 55_000, Opcodes.Participation.PRESENT,
                                SignedResult.Score.ZERO),
                        new SignedResult.Row(new SignedResult.Seat(1, 1, 0, -1, 0, SignedResult.GUEST), 55_000, Opcodes.Participation.PRESENT,
                                SignedResult.Score.ZERO)));
                SignedResult result = new SignedResult(match, key.sign(match.body()));
                storage.sql.update("INSERT INTO signed_results VALUES (?, ?, ?, ?)", matchId, match.issuer(), now, result.bytes());
                String signed = "/v1/signed-results/" + matchId;
                Assertions.assertTrue(evidence(router, authorization, signed).get("verified").getAsBoolean());
                Assertions.assertTrue(evidence(router, authorization, signed + "/receipts").getAsJsonArray("items").isEmpty());
                JsonObject details = evidence(router, authorization, pathToEvidence).getAsJsonObject("signedResult");
                Assertions.assertEquals(matchId.toString(), details.get("id").getAsString());
                Assertions.assertEquals(55_000, details.get("playedMs").getAsInt());

                // The evidence row must never retain a deleted envelope.
                storage.sql.update("DELETE FROM signed_results WHERE match_id = ?", matchId);
                Assertions.assertFalse(evidence(router, authorization, pathToEvidence).has("signedResult"));
                Assertions.assertEquals(403, router.handle("POST", incident + "/review", "127.0.0.1", authorization, true,
                        Router.json.toJson(Map.of("verdict", "CONFIRMED", "reason", "Own report"))).status());
                checkGameReports(router, storage.sql, authorization, subject, username);
                String report = UUID.randomUUID().toString();
                storage.sql.update("INSERT INTO player_reports VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        report, "b".repeat(64), 0, subject, 7, 8, "ABCDEF", "Conduct", now, "[]", report);
                String route = "reports/" + report + "/review";
                Assertions.assertEquals("REPORT_DISMISS", post(router, authorization, route,
                        Map.of("decision", "dismiss", "reason", "No evidence")).get("status").getAsString());
                Assertions.assertEquals(409, router.handle("POST", "/v1/" + route, "127.0.0.1", authorization, true,
                        Router.json.toJson(Map.of("decision", "accept", "reason", "Already reviewed"))).status());
                Assertions.assertEquals(403, router.handle("POST", "/v1/players/" + id + "/notes", "127.0.0.1", authorization,
                        true, Router.json.toJson(Map.of("note", "Self"))).status());
                post(router, authorization, "players/" + subject + "/notes", Map.of("note", "Test"));
                post(router, authorization, "bans", Map.of("target", "account", "value", Long.toString(subject), "duration", 60, "reason", "Test"));
                for (String path : List.of("auth/me", "players?q=" + username, "players/" + id, "matches?map=44", "admins", "audit",
                        "bans", "settings", "analytics/concurrency", "fairplay/events", "overview", "reports")) {
                    Router.Response response = router.handle("GET", "/v1/" + path, "127.0.0.1", authorization, false, "");
                    Assertions.assertEquals(200, response.status(), path);
                }
                Assertions.assertThrows(IllegalStateException.class, () -> storage.sql.update("UPDATE admin_audit SET result = ? WHERE FALSE", "ALTERED"));
                // Protection also covers empty selections and expired request ids.
                Assertions.assertThrows(IllegalStateException.class, () -> storage.sql.update("DELETE FROM admin_audit WHERE actor = ?",
                        Long.toString(id)));
                Operators.audit(storage.sql, "old", "TEST", username, "", "OK", "");
                storage.sql.update("INSERT INTO admin_audit(happened, actor, action, target, reason, result, client_ip) VALUES (0,'old','TEST',?,'','OK','')",
                        username);
                AdminService.expire(storage.sql, System.currentTimeMillis());
                Assertions.assertThrows(IllegalStateException.class, () -> storage.sql.update("DELETE FROM admin_audit WHERE happened = 0"));
                Assertions.assertThrows(IllegalStateException.class, () -> storage.sql.update("DELETE FROM admin_audit WHERE FALSE"));
                Assertions.assertEquals(2, storage.sql.queryOne("SELECT count(*) FROM admin_audit WHERE actor = 'old' AND target = ?",
                        row -> row.getInt(1), username).intValue());
            }
        }
    }

    private void checkGameReports(Router router, Sql sql, String auth, long subject, String scope) {
        List<Boolean> decisions = new java.util.ArrayList<>();
        String region = com.openrac.identity.PlayerKeys.hash(scope);
        GameReports queue = new GameReports(sql, region, (item, reviewer, accepted) -> decisions.add(accepted));
        router.reports = queue;
        GameReports.Detail detail = new GameReports.Detail("s:7", "a:" + subject, "Guest", "Player", 3, "Spam", "", 0, 255, List.of(), false);
        long now = System.currentTimeMillis();
        Assertions.assertTrue(queue.submit("game", 0, subject, 7, 8, "ABCDEF", "Spam", now, List.of(), detail));
        Assertions.assertFalse(queue.submit("game", 0, subject, 7, 8, "ABCDEF", "Spam", now + 1, List.of(), detail));
        GameReports.Pending item = queue.pending().getFirst();
        Assertions.assertEquals(detail, item.detail());
        Assertions.assertFalse(queue.review(item.number(), subject, "other", true));
        Assertions.assertFalse(queue.review(item.number(), 0, "s:7", true));
        String route = "reports/" + item.id() + "/review";
        post(router, auth, route, Map.of("decision", "accept", "reason", "Checked"));
        Assertions.assertTrue(queue.pending().isEmpty());
        Assertions.assertFalse(queue.review(item.number(), 0, "other", false));
        Assertions.assertTrue(queue.submit("game2", 0, subject, 7, 8, "GHIJKL", "Spam", now, List.of(), detail));
        GameReports.Pending second = queue.pending().getFirst();
        Assertions.assertTrue(queue.review(second.number(), 0, "other", false));
        Assertions.assertEquals(409, router.handle("POST", "/v1/reports/" + second.id() + "/review", "127.0.0.1", auth, true,
                Router.json.toJson(Map.of("decision", "accept", "reason", "Already reviewed"))).status());
        Assertions.assertEquals(List.of(true, false), decisions);
        sql.update("DELETE FROM player_reports WHERE server_scope = ?", region);
        Assertions.assertEquals(0, sql.queryOne("SELECT count(*) FROM game_report_details WHERE report_id = ?", row -> row.getInt(1), item.id()).intValue());
    }

    /**
     * @param router Service under test.
     * @param authorization Authenticated operator.
     * @param path Evidence URL.
     * @return The evidence projection at read time.
     */

    private JsonObject evidence(Router router, String authorization, String path) {
        Router.Response response = router.handle("GET", path, "127.0.0.1", authorization, false, "");
        Assertions.assertEquals(200, response.status());
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    /**
     * @param router Service under test.
     * @param auth Bearer header when required.
     * @param path Path relative to v1.
     * @param body Request fields.
     * @return The parsed response after a successful database mutation.
     */

    private JsonObject post(Router router, String auth, String path, Object body) {
        Router.Response response = router.handle("POST", "/v1/" + path, "127.0.0.1", auth, true, Router.json.toJson(body));
        Assertions.assertEquals(200, response.status(), path);
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    /** Empty registration list, with an authenticated link. */

    private static final class Link implements HubLink {
        /**
         * @param after Ignored event cursor.
         * @return An idle hub.
         */

        @Override
        public Admin.Snapshot snapshot(long after) {
            return new Admin.Snapshot("test", List.of(), List.of(), List.of());
        }

        /**
         * @param command Policy to apply.
         * @return Success.
         */

        @Override
        public String execute(Admin.Command command) {
            return "OK";
        }

        /** No services are held. */

        @Override
        public void close() {}
    }
}
