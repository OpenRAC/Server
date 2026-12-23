package com.openrac.api;

import at.favre.lib.crypto.bcrypt.BCrypt;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.Role;
import com.openrac.api.net.http.ApiResponse;
import com.openrac.api.service.ReportService;
import com.openrac.api.utils.JsonUtils;
import com.openrac.api.utils.auth.AuthenticatorCodes;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.database.Database;
import com.openrac.common.database.Sql;
import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.database.audit.AuditDao;
import com.openrac.common.database.audit.AuditRow;
import com.openrac.common.database.stats.PostgresStatsDao;
import com.openrac.common.model.fairplay.Evidence;
import com.openrac.common.model.results.HostElection;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.RosterEntry;
import com.openrac.common.model.results.Score;
import com.openrac.common.model.results.Seat;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.net.packets.model.events.EventEntry;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.events.ServerEvent;
import com.openrac.common.net.packets.model.party.GameResult;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.system.constants.EvidenceConstants;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.database.PostgresHubStorage;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Runs the API's statements against the hub's real PostgreSQL schema. The operator enrolls on one
 * instance of the API, and every test runs on the next one.
 */

@DisplayName("PostgreSQL administration")
class DatabaseTests {
    private static final String URL = System.getenv().getOrDefault("TEST_DATABASE_URL", "");
    private static final String USER = System.getenv().getOrDefault("TEST_DATABASE_USER", "openrac");
    private static final String PASSWORD = System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", "");
    private static final String PEER = "127.0.0.1";
    private static final int HASH_COST = 4;
    private static final int CODE_MILLIS = 30_000;
    private final long now = System.currentTimeMillis();
    private final String username = createName();
    private final String password = Secrets.createToken().substring(0, 28);
    private ServerKey key;
    private long operator;
    private long subject;
    private Storage storage;
    private Sql sql;
    private TestApi api;
    private String authorization = "";

    @BeforeEach
    void open() throws Exception {
        Assumptions.assumeFalse(URL.isBlank());
        key = TestKeys.create();
        insertAccounts();
        start();
        enroll();
        storage.close();
        start();
    }

    @AfterEach
    void close() {
        if (storage != null) storage.close();
    }

    @Test
    @DisplayName("A session survives a restart, and every resource reads the real tables")
    void testReads() {
        api.poll();
        Assertions.assertTrue(api.getServices().getNetworkServices().getState().isOnline());
        for (String path : List.of("auth/me", "players?q=" + username, "players/" + operator, "matches?map=44", "admins", "audit", "bans", "settings",
                "analytics/concurrency", "fairplay/events", "overview", "reports")) get(path);
    }

    @Test
    @DisplayName("Evidence shows the signed result of its match for as long as there is one")
    void testEvidence() {
        UUID matchId = UUID.randomUUID();
        String flag = "fairplay/flags/" + recordClaim(matchId);
        Assertions.assertFalse(get(flag + "/evidence").has("signedResult"));

        Match match = createMatch(matchId);
        SignedResult signed = new SignedResult(match, key.sign(SignedResult.createBody(match)));
        sql.update("INSERT INTO signed_results VALUES (?, ?, ?, ?)", matchId, match.issuer(), now, signed.serialize());
        Assertions.assertTrue(get("signed-results/" + matchId).get("verified").getAsBoolean());
        Assertions.assertTrue(get("signed-results/" + matchId + "/receipts").getAsJsonArray("items").isEmpty());
        JsonObject result = get(flag + "/evidence").getAsJsonObject("signedResult");
        Assertions.assertEquals(matchId.toString(), result.get("id").getAsString());
        Assertions.assertEquals(55_000, result.get("playedMs").getAsInt());

        // The evidence row must never retain a deleted envelope.
        sql.update("DELETE FROM signed_results WHERE match_id = ?", matchId);
        Assertions.assertFalse(get(flag + "/evidence").has("signedResult"));
        request(403, "POST", flag + "/review", Map.of("verdict", "CONFIRMED", "reason", "Own report"));
    }

    @Test
    @DisplayName("A report that no server waits for is reviewed once")
    void testReport() {
        String report = UUID.randomUUID().toString();
        sql.update("INSERT INTO player_reports VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", report, "b".repeat(64), 0, subject, 7, 8, "ABCDEF", "Conduct", now,
                "[]", report);
        String review = "reports/" + report + "/review";
        Assertions.assertEquals("REPORT_DISMISS", post(review, Map.of("decision", "dismiss", "reason", "No evidence")).get("status").getAsString());
        request(409, "POST", review, Map.of("decision", "accept", "reason", "Already reviewed"));
    }

    @Test
    @DisplayName("Staff and the game server decide the same queue of reports, and each report once")
    void testReportQueue() {
        List<Boolean> decisions = new ArrayList<>();
        String scope = PlayerKeys.hash(username);
        ReportService queue = new ReportService(sql, scope, (item, reviewer, accepted) -> decisions.add(accepted));
        api.getServices().getModerationServices().setGameReports(queue);
        ReportService.Detail detail = new ReportService.Detail("s:7", "a:" + subject, "Guest", "Player", 3, "Spam", "", 0, 255, List.of(), false);
        Assertions.assertTrue(queue.submit("game", 0, subject, 7, 8, "ABCDEF", "Spam", now, List.of(), detail));
        Assertions.assertFalse(queue.submit("game", 0, subject, 7, 8, "ABCDEF", "Spam", now + 1, List.of(), detail));

        ReportService.Pending first = queue.pending().getFirst();
        Assertions.assertEquals(detail, first.detail());
        Assertions.assertFalse(queue.review(first.number(), subject, "other", true));
        Assertions.assertFalse(queue.review(first.number(), 0, "s:7", true));
        post("reports/" + first.id() + "/review", Map.of("decision", "accept", "reason", "Checked"));
        Assertions.assertTrue(queue.pending().isEmpty());
        Assertions.assertFalse(queue.review(first.number(), 0, "other", false));

        Assertions.assertTrue(queue.submit("game2", 0, subject, 7, 8, "GHIJKL", "Spam", now, List.of(), detail));
        ReportService.Pending second = queue.pending().getFirst();
        Assertions.assertTrue(queue.review(second.number(), 0, "other", false));
        request(409, "POST", "reports/" + second.id() + "/review", Map.of("decision", "accept", "reason", "Already reviewed"));
        Assertions.assertEquals(List.of(true, false), decisions);

        sql.update("DELETE FROM player_reports WHERE server_scope = ?", scope);
        Assertions.assertEquals(0, count("SELECT count(*) FROM game_report_details WHERE report_id = ?", first.id()));
    }

    @Test
    @DisplayName("Notes and bans reach players, but never the operator itself")
    void testSanctions() {
        request(403, "POST", "players/" + operator + "/notes", Map.of("note", "Self"));
        post("players/" + subject + "/notes", Map.of("note", "Test"));
        post("bans", Map.of("target", "account", "value", Long.toString(subject), "duration", 60, "reason", "Test"));
    }

    @Test
    @DisplayName("The audit rejects modification")
    void testAudit() {
        // Protection also covers empty selections and expired request ids.
        for (String change : List.of("UPDATE admin_audit SET result = 'ALTERED' WHERE FALSE", "DELETE FROM admin_audit WHERE actor = '" + operator + "'"))
            Assertions.assertThrows(IllegalStateException.class, () -> sql.update(change));

        new AuditDao(sql).insert(new AuditRow("old", "TEST", username, "", "OK", ""));
        sql.update("INSERT INTO admin_audit(happened, actor, action, target, reason, result, client_ip) VALUES (0,'old','TEST',?,'','OK','')", username);
        api.getServices().getModerationServices().getGameActions().deleteExpired(sql, now);
        for (String deletion : List.of("DELETE FROM admin_audit WHERE happened = 0", "DELETE FROM admin_audit WHERE FALSE"))
            Assertions.assertThrows(IllegalStateException.class, () -> sql.update(deletion));

        Assertions.assertEquals(2, count("SELECT count(*) FROM admin_audit WHERE actor = 'old' AND target = ?", username));
    }

    /**
     * @return A name no other run of these tests took.
     */

    private static String createName() {
        return UUID.randomUUID().toString().substring(0, 15);
    }

    /**
     * Registers the operator and the player it judges, as the hub does, and gives the operator a match.
     */

    private void insertAccounts() {
        try (Database database = new Database(URL, USER, PASSWORD, 2)) {
            Sql hub = new Sql(database.getPool());
            PostgresHubStorage accounts = new PostgresHubStorage(hub);
            String hash = BCrypt.withDefaults().hashToString(HASH_COST, password.toCharArray());
            AccountRow account = accounts.getAccounts().insert(username, hash);
            operator = account.id();
            // An operator cannot sanction their own account.
            subject = accounts.getAccounts().insert(createName(), hash).id();

            PostgresStatsDao stats = new PostgresStatsDao(hub);
            stats.insertGame("LOCAL", "Test", new GameResult("rac3-60-1", "Game", 2, 44, 75, 1,
                    List.of(new GameResult.Player(operator, username, 1, 1, 0, 20, true))));
            stats.saveLadder(account, "rac3-60-1", 1, new int[]{20});
        }
    }

    /**
     * Starts an API on the database.
     */

    private void start() {
        storage = new Storage(URL, USER, PASSWORD);
        sql = storage.getSql();
        api = new TestApi(storage, key, new SilentHub(), Clock.systemUTC());
    }

    /**
     * Makes the operator an owner and signs it in for the first time.
     */

    private void enroll() {
        StaffGrants.grant(storage, operator, Role.OWNER);
        JsonObject login = post("auth/login", Map.of("username", username, "password", password));
        String code = AuthenticatorCodes.create(TestApi.readSeed(login), System.currentTimeMillis() / CODE_MILLIS);
        JsonObject session = post("auth/totp/setup", Map.of("challenge", login.get("challenge").getAsString(), "code", code));
        authorization = "Bearer " + session.get("token").getAsString();
    }

    /**
     * Records the operator's claim against the player.
     * @param match The signed match it happened in.
     * @return The flag it raised.
     */

    private long recordClaim(UUID match) {
        byte[] sample = new byte[20];
        sample[13] = 2;
        Evidence evidence = new Evidence(2, 0, 44, 2, operator, 10, 2, 0, Base64.getEncoder().encodeToString(sample));
        ServerEvent claim = new ServerEvent(EventKind.SUSPICIOUS, "ABCDEF", subject, 11, "DISPLACEMENT", EvidenceConstants.CLAIM, 1, 0, now, null,
                evidence, match);
        NetworkSnapshot snapshot = new NetworkSnapshot(SilentHub.BOOT, List.of(), List.of(), List.of(new EventEntry(1, 3, claim)));
        api.getServices().getHistoryServices().getTelemetry().record(snapshot, now);
        return get("fairplay/flags?server=3").getAsJsonArray("items").get(0).getAsJsonObject().get("id").getAsLong();
    }

    /**
     * @param id The match's identity.
     * @return A minute between the player and a guest, before it is signed.
     */

    private Match createMatch(UUID id) {
        Seat host = new Seat(0, 0, 0, -1, subject, key.publicKey());
        Seat guest = new Seat(1, 1, 0, -1, 0, SignedResult.GUEST);
        return new Match(id, key.publicKey(), 44, 2, 0, true, 0, now - 60_000, now, List.of(new HostElection(0, 0)), 1, 0, 0, -1, List.of(
                new RosterEntry(host, 55_000, Participation.PRESENT, Score.ZERO),
                new RosterEntry(guest, 55_000, Participation.PRESENT, Score.ZERO)));
    }

    /**
     * @param status The expected status.
     * @param method The verb.
     * @param path The path under /v1.
     * @param body The JSON body, or null for none.
     * @return The parsed answer.
     */

    private JsonObject request(int status, String method, String path, Object body) {
        ApiResponse response = api.handle(method, "/v1/" + path, PEER, authorization, true, body == null ? "" : JsonUtils.toJson(body));
        Assertions.assertEquals(status, response.status(), method + " " + path);
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    /**
     * @param path The path under /v1.
     * @return The answer, which must be a success.
     */

    private JsonObject get(String path) {
        return request(200, "GET", path, null);
    }

    /**
     * @param path The path under /v1.
     * @param body The JSON body.
     * @return The answer, which must be a success.
     */

    private JsonObject post(String path, Object body) {
        return request(200, "POST", path, body);
    }

    /**
     * @param query A statement that counts.
     * @param parameters Its values.
     * @return The count.
     */

    private int count(String query, Object... parameters) {
        return sql.queryOne(query, row -> row.getInt(1), parameters);
    }
}
