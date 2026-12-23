package com.openrac.api;

import at.favre.lib.crypto.bcrypt.BCrypt;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.fairplay.Evidence;
import com.openrac.hub.accounts.Account;
import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.database.Sql;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.model.Roles;

import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/** Exercises every HTTP resource at the routing boundary with an in-process hub double. */

@DisplayName("Operator resources")
class ApiTests {
    private static final String PEER = "192.0.2.7";
    private final String password = Factors.token().substring(0, 24);
    private final MutableClock clock = new MutableClock();
    private final FakeHub hub = new FakeHub();
    private Storage storage;
    private Router router;
    private Sql sql;
    private String auth = "";

    @Test
    @DisplayName("Only submitted evidence can show a private message")
    void testWhisperReceipt() {
        OutgoingPacket echo = new OutgoingPacket(Packets.WHISPER.ordinal(), 1);
        echo.writeInt(3);
        echo.writeString("Sender");
        echo.writeLong(4);
        echo.writeInt(5);
        echo.writeInt(6);
        echo.writeBytes("Hello".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        byte[] frame = echo.toByteArray();
        Assertions.assertNull(ChatText.read(new InputBuffer(frame), 128));
        Assertions.assertEquals("Whisper · Session 3 · Hello", ChatText.describe(java.util.Base64.getEncoder().encodeToString(frame)));
        frame[6] = 1;
        Assertions.assertEquals("Unreadable receipt", ChatText.describe(java.util.Base64.getEncoder().encodeToString(frame)));
    }

    @BeforeEach
    void prepare() throws Exception {
        MemoryAccountStore accounts = new MemoryAccountStore();
        AccountController.setStore(accounts);
        String hash = BCrypt.withDefaults().hashToString(4, password.toCharArray());
        accounts.create("Operator", hash);
        accounts.create("Player", hash);
        storage = new Storage("", "", "");
        sql = storage.sql;
        Operators.change(sql, null, 1, Role.OWNER, null);
        router = new Router(storage, new ServerKey.Jdk(KeyPairGenerator.getInstance("Ed25519").generateKeyPair()), hub, clock);
    }

    @AfterEach
    void release() {
        storage.close();
        AccountController.setStore(new MemoryAccountStore());
    }

    /**
     * @param status Expected HTTP status.
     * @param method HTTP verb.
     * @param path Path relative to v1.
     * @param body Optional request fields.
     * @return The parsed result after checking the HTTP status.
     */

    private JsonObject request(int status, String method, String path, Object body) {
        Router.Response result = router.handle(method, "/v1/" + path, PEER, auth, true, body == null ? "" : Router.json.toJson(body));
        Assertions.assertEquals(status, result.status(), method + " " + path);
        return JsonParser.parseString(result.body()).getAsJsonObject();
    }

    /**
     * @param path Path relative to v1.
     * @return A successful resource read.
     */

    private JsonObject get(String path) {
        return request(200, "GET", path, null);
    }

    /**
     * @param path Path relative to v1.
     * @param body Request fields.
     * @return A successful mutation.
     */

    private JsonObject post(String path, Object body) {
        return request(200, "POST", path, body);
    }

    /** @return A password challenge for the generated operator. */

    private JsonObject password() {
        return post("auth/login", Map.of("username", "Operator", "password", password));
    }

    /** @return A first session after verifying the freshly issued TOTP seed. */

    private JsonObject enroll() {
        JsonObject first = password();
        Assertions.assertEquals("totp_setup_required", first.get("status").getAsString());
        String code = Factors.code(seed(first), clock.millis() / 30_000);
        JsonObject session = post("auth/totp/setup", Map.of("challenge", first.get("challenge").getAsString(), "code", code));
        auth = "Bearer " + session.get("token").getAsString();
        return session;
    }

    static byte[] seed(JsonObject login) {
        String secret = login.get("provisioningUri").getAsString().split("secret=")[1].split("&")[0];
        byte[] decoded = new byte[20];
        int used = 0;
        int group = 0;
        int index = 0;
        for (char symbol : secret.toCharArray()) {
            group = group << 5 | "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".indexOf(symbol);
            used += 5;
            if (used >= 8) {
                used -= 8;
                decoded[index++] = (byte) (group >> used);
            }
        }
        return decoded;
    }

    /**
     * Change the fixture role without revoking its test session.
     * @param role Role under test.
     */

    private long reveals() {
        return sql.queryOne("SELECT count(*) FROM admin_audit WHERE action = 'REVEAL'", row -> row.getLong(1)).longValue();
    }

    private void role(Role role) {
        sql.update("UPDATE admin_roles SET role_name = ? WHERE account_id = 1", role.name());
    }

    /** Exercises hub-wide authorization without exposing any home material. */

    @Nested
    @DisplayName("Social resources")
    class SocialTests {
        @Test
        @DisplayName("Home reads and revision-bound moderation enforce permission and audit")
        void testSocialResources() {
            enroll();
            role(Role.VIEWER);
            for (String path : List.of("clans", "recoveries", "mirrors"))
                Assertions.assertEquals(1, get(path).getAsJsonArray("items").size());
            Assertions.assertEquals("Bolts", get("clans/2").get("name").getAsString());
            Assertions.assertEquals(3, get("recoveries/2").get("approvals").getAsInt());
            String clan = "clans/2/moderate";
            String cancel = "recoveries/2/cancel";
            Map<String, Object> clear = Map.of("action", "CLEAR_NOTICE", "revision", 1, "reason", "Abuse");
            Map<String, Object> veto = Map.of("revision", 1, "reason", "Disputed");
            role(Role.MODERATOR);
            request(403, "POST", clan, clear);
            role(Role.ADMIN);
            request(403, "POST", cancel, veto);
            request(422, "POST", clan, Map.of("action", "DISBAND", "revision", 1));
            request(422, "POST", clan, Map.of("action", "REMOVE_MEMBER", "revision", 1, "reason", "Abuse"));
            request(403, "POST", clan, Map.of("action", "REMOVE_MEMBER", "account", 1, "revision", 1, "reason", "Abuse"));
            post(clan, clear);
            post(clan, Map.of("action", "REMOVE_MEMBER", "account", 2, "revision", 1, "reason", "Spam"));
            post(clan, Map.of("action", "DISBAND", "revision", 1, "reason", "Abuse"));
            role(Role.OWNER);
            request(409, "POST", cancel, Map.of("revision", 2, "reason", "Disputed"));
            request(422, "POST", cancel, Map.of("revision", 1, "reason", " "));
            post(cancel, veto);
            Assertions.assertEquals(4, get("audit?action=CANCEL_RECOVERY").getAsJsonArray("items").size());
            Assertions.assertEquals(1, get("audit?action=CLAN_CLEAR_NOTICE").getAsJsonArray("items").size());
        }
    }

    /** Verifies the signed index independently from the legacy endpoints. */

    @Nested
    @DisplayName("Signed results")
    class ResultTests {
        @Test
        @DisplayName("Viewers can detect corruption and inspect receipts and tied ranks")
        void testSignedIndex() {
            request(401, "GET", "signed-results", null);
            enroll();
            role(Role.VIEWER);
            java.util.UUID id = java.util.UUID.randomUUID();
            String path = "signed-results/" + id;
            request(404, "GET", path, null);
            request(422, "GET", "signed-results/bad", null);
            request(404, "GET", "verified-rankings/2", null);
            sql.update("INSERT INTO signed_results VALUES (?, ?, ?, ?)", id, PlayerKeys.hash("issuer"), 1, new byte[]{1});
            sql.update("INSERT INTO result_receipts VALUES (?, 'SERVER', 'CONFLICT', ?, ?, 1, 2, 3)",
                    id, PlayerKeys.hash("other"), PlayerKeys.hash("row").repeat(2));
            Assertions.assertEquals(1, get("signed-results?limit=1").getAsJsonArray("items").size());
            JsonObject detail = get(path);
            Assertions.assertFalse(detail.get("verified").getAsBoolean());
            Assertions.assertFalse(detail.has("roster"));
            Assertions.assertEquals(1, detail.get("conflicts").getAsInt());
            Assertions.assertEquals(3, get(path + "/receipts").getAsJsonArray("items").get(0).getAsJsonObject().get("count").getAsInt());
            for (int account = 1; account <= 3; account++)
                sql.update("INSERT INTO verified_rankings VALUES (?, ?, 1, 0, 0, 0, 0, 0, 1000)", account, Math.min(2, account));
            Assertions.assertEquals(1, get("verified-rankings/2").get("position").getAsInt());
            Assertions.assertEquals(3, get("verified-rankings/1").get("position").getAsInt());
            Assertions.assertTrue(get("matches").getAsJsonArray("items").isEmpty());
        }
    }

    @Nested
    @DisplayName("Password, second factor and expiry")
    class AuthenticationTests {
        @Test
        @DisplayName("Public endpoints, missing header, missing bearer, input types and audit failures")
        void testAccess() {
            Assertions.assertEquals("MEMORY", get("health").get("db").getAsString());
            Assertions.assertTrue(get("version").has("api"));
            request(401, "GET", "auth/me", null);
            Assertions.assertEquals(403, router.handle("POST", "/v1/auth/login", PEER, "", false, "{}").status());
            Assertions.assertEquals(422, router.handle("POST", "/v1/auth/login", PEER, "", true, "{\"a\":1,\"a\":2}").status());
            request(401, "POST", "auth/login", Map.of("username", "Player", "password", password));
            request(401, "POST", "auth/login", Map.of("username", "Operator", "password", Factors.token()));
            Assertions.assertEquals(4, sql.queryOne("SELECT count(*) FROM admin_audit", row -> row.getInt(1)).intValue());
        }

        @Test
        @DisplayName("Recovery and TOTP are single use and challenge failures consume the challenge")
        void testFactors() {
            JsonObject first = password();
            byte[] seed = seed(first);
            String code = Factors.code(seed, clock.millis() / 30_000);
            JsonObject second = post("auth/totp/setup", Map.of("challenge", first.get("challenge").getAsString(), "code", code));
            String recovery = second.getAsJsonArray("recoveryCodes").get(0).getAsString();
            Assertions.assertEquals(10, second.getAsJsonArray("recoveryCodes").size());
            JsonObject login = password();
            Assertions.assertEquals("totp_required", login.get("status").getAsString());
            String challenge = login.get("challenge").getAsString();
            request(401, "POST", "auth/totp", Map.of("challenge", challenge, "code", code));
            request(401, "POST", "auth/totp", Map.of("challenge", challenge, "code", recovery));
            post("auth/totp", Map.of("challenge", password().get("challenge").getAsString(), "code", recovery));
            request(401, "POST", "auth/totp", Map.of("challenge", password().get("challenge").getAsString(), "code", recovery));
            clock.now += 30_000;
            post("auth/totp", Map.of("challenge", password().get("challenge").getAsString(), "code", Factors.code(seed, clock.millis() / 30_000)));
            Assertions.assertFalse(sql.queryOne("SELECT sealed_seed FROM admin_totp", row -> row.getString(1)).contains(Factors.base32(seed)));
            Assertions.assertEquals(9, sql.queryOne("SELECT count(*) FROM admin_recovery_codes", row -> row.getInt(1)).intValue());
        }

        @Test
        @DisplayName("Logout, idle timeout, maximum age and hashed bearer storage")
        void testSession() {
            enroll();
            String stored = sql.queryOne("SELECT token_hash FROM admin_sessions", row -> row.getString(1));
            Assertions.assertTrue(Factors.equal(PlayerKeys.hash(auth.substring(7)), stored));
            Assertions.assertEquals("owner", get("auth/me").get("role").getAsString());
            router.live.poll();
            clock.now += 1_799_000;
            Assertions.assertEquals(200, router.handle("GET", "/v1/sessions/live", PEER, auth, false, "", false).status());
            Assertions.assertEquals(200, router.handle("GET", "/v1/events/stream", PEER, auth, false, "").status());
            clock.now += 1000;
            request(401, "GET", "auth/me", null);
            sql.update("UPDATE admin_sessions SET issued = ?, touched = ?", clock.now - 43_200_000, clock.now);
            request(401, "GET", "auth/me", null);
            sql.update("UPDATE admin_sessions SET issued = ?", clock.now);
            post("auth/logout", Map.of());
            request(401, "GET", "auth/me", null);
        }

        @Test
        @DisplayName("A password challenge is bound to the peer and expires after five minutes")
        void testChallenge() {
            JsonObject login = password();
            String body = Router.json.toJson(Map.of("challenge", login.get("challenge").getAsString(), "code", Factors.code(seed(login), clock.now / 30_000)));
            Assertions.assertEquals(401, router.handle("POST", "/v1/auth/totp/setup", "192.0.2.9", "", true, body).status());
            login = password();
            clock.now += 300_000;
            request(401, "POST", "auth/totp/setup", Map.of("challenge", login.get("challenge").getAsString(), "code", Factors.code(seed(login), clock.now / 30_000)));
        }

        @Test
        @DisplayName("An account locks across addresses, and one peer cannot spray unrelated names")
        void testThrottle() {
            for (int index = 0; index < 5; index++)
                request(401, "POST", "auth/login", Map.of("username", "Operator", "password", Factors.token()));

            Assertions.assertEquals(429, router.handle("POST", "/v1/auth/login", "192.0.2.9", "", true,
                    Router.json.toJson(Map.of("username", "operator", "password", password))).status());
            clock.now += 600_001;
            enroll();
            for (int index = 0; index < 30; index++)
                request(401, "POST", "auth/login", Map.of("username", "Unknown" + index, "password", Factors.token()));
            request(429, "POST", "auth/login", Map.of("username", "Operator", "password", password));
        }
    }

    @Nested
    @DisplayName("Authorization and live views")
    class ResourceTests {
        @BeforeEach
        void setup() {
            enroll();
            router.live.poll();
            Assertions.assertTrue(router.live.online());
        }

        private Admin.Submission game(String scope, Admin.Operation op, String subject, List<Admin.Evidence> evidence) {
            return new Admin.Submission(1, scope, new Admin.GameAction(java.util.UUID.randomUUID().toString(), op,
                    1, 10, Roles.OWNER, 2, 20, Roles.PLAYER, subject, "ABCDEF", 3600, "Conduct", evidence, "OK"));
        }

        @Test
        @DisplayName("Scoped actions recheck rank and audit exactly once")
        void testScopedActionsRecheckRankAndAuditExactlyOnce() throws Exception {
            String scope = PlayerKeys.hash("region");
            long now = System.currentTimeMillis();
            Admin.Submission action = game(scope, Admin.Operation.BAN_DEVICE, PlayerKeys.hash("installation"), List.of());
            Assertions.assertEquals("FORBIDDEN", AdminService.accept(sql, action, now));
            AdminService.assign(sql, scope, 1, Roles.OWNER);
            post("server-roles", Map.of("scope", scope, "account", 2, "role", "owner"));
            Assertions.assertEquals(2, get("server-roles").getAsJsonArray("items").size());
            Assertions.assertEquals("FORBIDDEN", AdminService.accept(sql, game(scope, Admin.Operation.MUTE_CHAT, "", List.of()), now));
            request(403, "POST", "bans", Map.of("target", "account", "value", "2", "duration", 60, "reason", "Policy"));
            post("server-roles", Map.of("scope", scope, "account", 2, "role", "player"));
            Admin.Submission ban = game(scope, Admin.Operation.BAN_DEVICE, PlayerKeys.hash("installation"), List.of());
            Admin.Submission key = game(scope, Admin.Operation.BAN_KEY, PlayerKeys.hash("root"), List.of());
            try (ExecutorService pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                Future<String> first = pool.submit(() -> AdminService.accept(sql, ban, now));
                Future<String> retry = pool.submit(() -> AdminService.accept(sql, ban, now));
                Future<String> second = pool.submit(() -> AdminService.accept(sql, key, now));
                for (Future<String> answer : List.of(first, retry, second)) Assertions.assertEquals("OK", answer.get());
            }
            Assertions.assertEquals(2, sql.queryOne("SELECT count(*) FROM bans WHERE server_scope = ?", row -> row.getInt(1), scope).intValue());
            Assertions.assertEquals(2, get("audit?action=BAN_DEVICE").getAsJsonArray("items").size());
            Assertions.assertEquals("OK", AdminService.accept(sql, game(scope, Admin.Operation.MUTE_VOICE, "", List.of()), now));
            Admin.Policy policy = com.openrac.hub.admin.Policies.load(sql);
            Assertions.assertEquals(now + 3600000, policy.forScope(scope).limits(2, "", null).voice());
            Assertions.assertEquals(0, policy.forScope(scope).limits(2, "", null).chat());
            Assertions.assertEquals(0, policy.forScope("other").limits(2, "", null).voice());
        }

        @Test
        @DisplayName("Scoped kick checks only that server and protects web operators")
        void testScopedKickChecksOnlyThatServerAndProtectsWebOperators() {
            String first = PlayerKeys.hash("A"), second = PlayerKeys.hash("B");
            Auth.Principal owner = new Auth.Principal(1, "Operator", Role.OWNER, "");
            AdminService.assign(sql, first, 2, Roles.OWNER);
            Assertions.assertThrows(Problem.class, () -> AdminService.target(sql, owner, 2, first));
            Assertions.assertThrows(Problem.class, () -> AdminService.target(sql, owner, 2));
            Assertions.assertDoesNotThrow(() -> AdminService.target(sql, owner, 2, second));
            AdminService.assign(sql, second, 1, Roles.OWNER);
            sql.update("INSERT INTO admin_roles VALUES (?, ?, ?, ?)", 2, "OWNER", null, System.currentTimeMillis());
            Admin.Policy policy = com.openrac.hub.admin.Policies.load(sql);
            Assertions.assertEquals(Roles.OWNER, policy.forScope(second).protection(2));
            Assertions.assertEquals(Roles.PLAYER, policy.forScope(second).role(2));
            Assertions.assertEquals(Roles.PLAYER, policy.forScope("").protection(2));
            Assertions.assertEquals("FORBIDDEN", AdminService.accept(sql, game(second, Admin.Operation.KICK, "", List.of()), System.currentTimeMillis()));
        }

        @Test
        @DisplayName("Reports deduplicate expire and stay restricted")
        void testReportsDeduplicateExpireAndStayRestricted() {
            String scope = PlayerKeys.hash("region");
            long now = System.currentTimeMillis();
            Admin.Evidence proof = new Admin.Evidence(1, now, PlayerKeys.hash("cHJvb2Y="), "cHJvb2Y=");
            Admin.Submission report = game(scope, Admin.Operation.REPORT, "", List.of(proof));
            Assertions.assertEquals("OK", AdminService.accept(sql, report, now));
            Assertions.assertEquals("DUPLICATE", AdminService.accept(sql, game(scope, Admin.Operation.REPORT, "", List.of(proof)), now));
            Admin.Evidence invalid = new Admin.Evidence(1, now, proof.digest(), "forged");
            Assertions.assertEquals("INVALID_INPUT", AdminService.accept(sql, game(scope, Admin.Operation.REPORT, "", List.of(invalid)), now));
            JsonArray reports = get("reports").getAsJsonArray("items");
            Assertions.assertEquals(1, reports.size());
            JsonObject saved = reports.get(0).getAsJsonObject();
            Assertions.assertEquals("ABCDEF", saved.get("room").getAsString());
            Assertions.assertEquals(10, saved.get("reporterSession").getAsInt());
            Assertions.assertEquals(20, saved.get("subjectSession").getAsInt());
            Assertions.assertFalse(get("audit").toString().contains(proof.record()));
            Assertions.assertEquals("PENDING", saved.get("status").getAsString());
            String path = "reports/" + saved.get("id").getAsString() + "/review";
            Map<String, String> verdict = Map.of("decision", "accept", "reason", "Confirmed");
            role(Role.MODERATOR);
            request(403, "POST", path, verdict);
            role(Role.ADMIN);
            sql.update("UPDATE player_reports SET reporter = 1");
            request(403, "POST", path, verdict);
            sql.update("UPDATE player_reports SET reporter = 0, subject = 2");
            Assertions.assertEquals("REPORT_ACCEPT", post(path, verdict).get("status").getAsString());
            request(409, "POST", path, Map.of("decision", "dismiss", "reason", "Duplicate"));
            Assertions.assertEquals("REPORT_ACCEPT", get("reports").getAsJsonArray("items").get(0).getAsJsonObject().get("status").getAsString());
            role(Role.VIEWER);
            request(403, "GET", "reports", null);
            AdminService.expire(sql, now + 90 * AdminService.DAY);
            Assertions.assertEquals(0, sql.queryOne("SELECT count(*) FROM player_reports", row -> row.getInt(1)).intValue());
            Assertions.assertEquals(3, sql.queryOne("SELECT count(*) FROM admin_audit WHERE action = 'REPORT'", row -> row.getInt(1)).intValue());
            AdminService.expire(sql, now + 366 * AdminService.DAY);
            Assertions.assertEquals(3, sql.queryOne("SELECT count(*) FROM admin_audit WHERE action = 'REPORT'", row -> row.getInt(1)).intValue());
        }

        @Test
        @DisplayName("Appeals use the same ban and can only be decided once")
        void testAppealsUseTheSameBanAndCanOnlyBeDecidedOnce() {
            String id = post("bans", Map.of("target", "ip_prefix", "value", "2001:db8::2/64", "duration", 300, "reason", "Review")).get("id").getAsString();
            String appeal = post("appeals", Map.of("ban", id, "message", "Shared network")).get("id").getAsString();
            Map<String, Object> body = Map.of("id", appeal, "accept", true, "reason", "Verified");
            role(Role.MODERATOR);
            request(403, "POST", "appeals", body);
            role(Role.ADMIN);
            post("appeals", body);
            request(404, "POST", "appeals", body);
            Assertions.assertTrue(get("appeals").toString().contains("ACCEPT"));
            Assertions.assertNotNull(sql.queryOne("SELECT revoked FROM bans WHERE id = ?", row -> row.getObject(1), id));
        }

        /** A single correlated incident, exactly as delivered by the hub's event cursor. */
        private long claim(int server, int seq) {
            return claim(server, seq, 3);
        }

        private long claim(int server, int seq, long reporter) {
            long now = System.currentTimeMillis();
            byte[] bytes = new byte[20];
            bytes[13] = 3;
            Evidence evidence = new Evidence(42, 1, 44, 2, reporter, 8, 3, 0, java.util.Base64.getEncoder().encodeToString(bytes));
            Admin.Event event = new Admin.Event(Admin.Kind.SUSPICIOUS, "ABCDEF", 2, 9, "SPEED", Evidence.CLAIM, 1, 0, now, null, evidence);
            new Analytics(storage).sample(new Admin.Snapshot("boot", List.of(), List.of(), List.of(new Admin.Entry(seq, server, event))), now);
            return get("fairplay/flags?source=PLAYER_CLAIM&server=" + server).getAsJsonArray("items").get(0).getAsJsonObject().get("id").getAsLong();
        }

        @Test
        @DisplayName("Scoped grants do not promote panel users or bypass the audit")
        void testScopedPanelPermissions() {
            String scope = Admin.scope(hub.snapshot(0).servers().getFirst());
            Map<String, Object> grant = Map.of("account", 2, "scope", scope, "role", "admin");
            for (Role role : List.of(Role.VIEWER, Role.MODERATOR, Role.ADMIN)) {
                role(role);
                request(403, "POST", "server-roles", grant);
                request(403, "GET", "server-roles", null);
                request(403, "POST", "ban-lists", Map.of());
            }
            role(Role.VIEWER);
            request(403, "GET", "appeals", null);
            request(403, "POST", "appeals", Map.of());
            request(403, "GET", "reports", null);
            role(Role.OWNER);
            post("server-roles", grant);
            Assertions.assertEquals(1, get("server-roles").getAsJsonArray("items").size());
            Assertions.assertEquals(1, get("admins").getAsJsonArray("items").size());
            Assertions.assertEquals(4, get("audit?action=SERVER_ROLE").getAsJsonArray("items").size());
        }

        @Test
        @DisplayName("Only live, in-scope accounts with a fresh qualifying score can use trusted admission")
        void testTrustProjection() {
            long now = System.currentTimeMillis();
            Admin.Server server = hub.snapshot(0).servers().getFirst();
            FairPlay.publish(sql, hub, "boot", server, now);
            Admin.Scores scores = hub.last.scores();
            Assertions.assertTrue(scores.permits(2, 50, now));
            Assertions.assertFalse(scores.permits(2, 51, now));
            Assertions.assertFalse(scores.permits(2, 0, now));
            Assertions.assertFalse(scores.permits(1, 1, now));
            Assertions.assertFalse(scores.permits(2, 50, scores.expires()));
            long flag = claim(1, 3);
            post("fairplay/flags/" + flag + "/review", Map.of("verdict", "CONFIRMED", "reason", "Verified"));
            FairPlay.publish(sql, hub, "boot", server, now);
            Assertions.assertFalse(hub.last.scores().permits(2, 50, now));
            FairPlay.publish(sql, hub, "next", server, now);
            Assertions.assertTrue(hub.last.scores().permits(2, 50, now));
        }

        @Test
        @DisplayName("Review is authorized, single use and audited. Reputation stays on the reporting server")
        void testReview() {
            long id = claim(1, 3);
            String base = "fairplay/flags/" + id;
            JsonObject detail = get(base + "/evidence");
            Assertions.assertEquals(0.5, detail.get("weight").getAsDouble());
            Assertions.assertEquals(2, detail.getAsJsonArray("checks").size());
            Assertions.assertEquals(1, detail.getAsJsonArray("samples").size());
            Assertions.assertEquals(id, get("fairplay/events?type=SUSPICIOUS").getAsJsonArray("items").get(0).getAsJsonObject().get("id").getAsLong());
            Map<String, String> reject = Map.of("verdict", "FALSE", "reason", "Verified scripted placement");
            role(Role.VIEWER);
            request(403, "POST", base + "/review", reject);
            role(Role.ADMIN);
            request(422, "POST", base + "/review", Map.of("verdict", "BAN", "reason", "invalid"));
            post(base + "/review", reject);
            request(409, "POST", base + "/review", reject);
            Assertions.assertEquals("FALSE", get(base + "/evidence").get("verdict").getAsString());
            Assertions.assertEquals(1, sql.queryOne("SELECT COUNT(*) FROM admin_audit WHERE action = 'FAIRPLAY_REVIEW' AND result = 'OK'",
                    row -> row.getInt(1)).intValue());
            long next = claim(1, 4);
            Assertions.assertEquals(0.4, get("fairplay/flags/" + next + "/evidence").get("weight").getAsDouble());
            post("fairplay/flags/" + next + "/review", Map.of("verdict", "CONFIRMED", "reason", "Checked the replay"));
            long other = claim(2, 5);
            JsonObject separate = get("fairplay/flags/" + other + "/evidence");
            Assertions.assertEquals(0.5, separate.get("weight").getAsDouble());
            Assertions.assertEquals(0, separate.getAsJsonObject("trust").get("confirmed").getAsInt());
            Assertions.assertEquals(1, get(base + "/evidence").getAsJsonObject("trust").get("confirmed").getAsInt());
            long own = claim(1, 6, 1);
            request(403, "POST", "fairplay/flags/" + own + "/review", reject);
            Assertions.assertTrue(get("bans").getAsJsonArray("items").isEmpty());
            Analytics.rollup(sql, System.currentTimeMillis() + 91 * Analytics.DAY, 90 * Analytics.DAY);
            request(404, "GET", base + "/evidence", null);
        }

        @Test
        @DisplayName("A region mismatch has a round, no claimant and no player verdict")
        void testIntegrityEvidence() {
            JsonObject flag = get("fairplay/flags?source=SERVER_INTEGRITY").getAsJsonArray("items").get(0).getAsJsonObject();
            String base = "fairplay/flags/" + flag.get("id").getAsLong();
            JsonObject detail = get(base + "/evidence");
            Assertions.assertEquals(1, detail.get("round").getAsInt());
            Assertions.assertFalse(detail.has("reporter"));
            Assertions.assertEquals("OBSERVED", detail.get("verdict").getAsString());
            request(404, "POST", base + "/review", Map.of("verdict", "FALSE", "reason", "Not a claim"));
            request(422, "GET", "fairplay/flags?source=unknown", null);
            request(422, "GET", "fairplay/flags?limit=101", null);
            request(404, "GET", "fairplay/flags/9999/evidence", null);
        }

        @Test
        @DisplayName("Server, room, session, player, analytics, fair play, audit and settings reads")
        void testReads() {
            Assertions.assertEquals(1, get("overview").get("playersOnline").getAsInt());
            Assertions.assertEquals(1, get("servers").getAsJsonArray("items").size());
            Assertions.assertTrue(get("servers/1").get("adminActions").getAsBoolean());
            Assertions.assertEquals(1, get("rooms?server=1&state=STARTED").getAsJsonArray("items").size());
            Assertions.assertTrue(get("rooms/1-ABCDEF").has("timeline"));
            Assertions.assertTrue(get("sessions/live").getAsJsonArray("items").size() > 0);
            Assertions.assertTrue(get("events/stream").get("ready").getAsBoolean());
            Assertions.assertEquals(1, get("players?q=Play").getAsJsonArray("items").size());
            Assertions.assertTrue(get("players/2").has("identityLog"));
            Assertions.assertTrue(get("players?limit=1").has("nextCursor"));
            Assertions.assertEquals(1, get("players?cursor=1").getAsJsonArray("items").size());
            Assertions.assertTrue(get("settings").has("limits"));
            Assertions.assertTrue(get("admins").has("items"));
            get("sessions/live?reveal=true");
            Assertions.assertTrue(get("audit?action=REVEAL").getAsJsonArray("items").size() > 0);
            Assertions.assertEquals(1, get("fairplay/events?type=SUSPICIOUS").getAsJsonArray("items").size());
            Assertions.assertEquals(1, get("fairplay/events?type=REFUSAL").getAsJsonArray("items").size());
            Assertions.assertEquals(5, get("analytics/refusals?bucket=minute&group=channel").getAsJsonArray("items").get(0).getAsJsonObject().get("value").getAsInt());
            Assertions.assertEquals(1, get("analytics/peak_players?bucket=hour").getAsJsonArray("items").size());
            Assertions.assertEquals(1, get("analytics/chat?bucket=day").getAsJsonArray("items").size());
            request(404, "GET", "analytics/other", null);
            request(422, "GET", "rooms?limit=0", null);
            request(422, "GET", "matches?from=bad", null);
            request(404, "GET", "players/999", null);
            request(404, "GET", "servers/999", null);
            request(422, "GET", "servers/2147483648", null);
            request(404, "GET", "matches/999", null);
        }

        @Test
        @DisplayName("Codes come with readable names, and unknown codes say so")
        void testNames() {
            JsonObject room = get("rooms/1-ABCDEF");
            Assertions.assertEquals("Up Your Arsenal", room.get("gameName").getAsString());
            Assertions.assertEquals("Metropolis", room.get("mapName").getAsString());
            Assertions.assertEquals("Deathmatch", room.get("modeName").getAsString());
            Assertions.assertEquals("Room ABCDEF", room.get("name").getAsString());
            Assertions.assertEquals("Player", room.get("hostName").getAsString());
            Assertions.assertEquals("PAL", room.getAsJsonArray("members").get(0).getAsJsonObject().get("discName").getAsString());
            Assertions.assertEquals("No mods", room.getAsJsonArray("members").get(0).getAsJsonObject().get("modSetName").getAsString());
            Assertions.assertEquals("Up Your Arsenal", get("overview").getAsJsonObject("names").getAsJsonObject("games").get("rac3-60-1").getAsString());
            Assertions.assertTrue(get("catalog").getAsJsonObject("maps").getAsJsonArray("rac3").size() == 16);

            Assertions.assertEquals("Unknown (99)", Names.map("rac3-60-1", 99));
            Assertions.assertEquals("Unknown (rac9-1-1)", Names.game("rac9-1-1"));
            Assertions.assertEquals("Unknown (4)", Names.disc("4"));
            Assertions.assertEquals("Not chosen yet", Names.map("rac3-pal-1", 0));
            Assertions.assertEquals("Not chosen yet", Names.mode("rac3-pal-1", 0, 0));
            Assertions.assertEquals("Siege", Names.mode("rac3-pal-1", 40, 0));
            Assertions.assertNull(Names.map("rac1-60-1", 0));
            Assertions.assertNull(Names.mode("rac1-60-1", 0, 0));
            Assertions.assertEquals("Up Your Arsenal (PAL)", Names.game("rac3-pal-1"));
        }

        @Test
        @DisplayName("Addresses stay masked and unaudited until a privileged reader asks for them")
        void testReveal() {
            long before = reveals();
            JsonObject plain = get("sessions/live").getAsJsonArray("items").get(0).getAsJsonObject();
            Assertions.assertEquals("MASKED", plain.get("ip").getAsString());
            get("servers");
            Assertions.assertEquals(before, reveals());

            JsonObject shown = get("sessions/live?reveal=true").getAsJsonArray("items").get(0).getAsJsonObject();
            Assertions.assertNotEquals("MASKED", shown.get("ip").getAsString());
            Assertions.assertEquals(before + 1, reveals());

            role(Role.VIEWER);
            Assertions.assertEquals("MASKED", get("sessions/live?reveal=true").getAsJsonArray("items").get(0).getAsJsonObject().get("ip").getAsString());
            Assertions.assertEquals("MASKED", get("servers/1").get("host").getAsString());
            Assertions.assertEquals(before + 1, reveals());
            request(422, "GET", "sessions/live?reveal=false", null);
        }

        @Test
        @DisplayName("Revealing audit addresses cannot move a page underneath its reader")
        void testAuditCursor() {
            get("sessions/live?reveal=true");
            JsonObject first = get("audit?limit=1");
            JsonObject second = get("audit?limit=1&cursor=" + first.get("nextCursor").getAsString());
            long newest = first.getAsJsonArray("items").get(0).getAsJsonObject().get("id").getAsLong();
            long older = second.getAsJsonArray("items").get(0).getAsJsonObject().get("id").getAsLong();
            Assertions.assertTrue(older < newest);
            request(422, "GET", "audit?cursor=bad", null);
        }

        @Test
        @DisplayName("Untrusted forwarded peers cannot spoof the audited address")
        void testForwarding() {
            Assertions.assertEquals(PEER, HttpHandler.address(PEER, List.of("127.0.0.1")));
            Assertions.assertEquals(PEER, HttpHandler.address(PEER, List.of("127.0.0.1", "192.0.2.1")));
        }

        @Test
        @DisplayName("Role hierarchy, session revocation and last owner")
        void testRoles() {
            Map<String, Object> grant = Map.of("account", 2, "role", "admin");
            post("admins", grant);
            post("admins/2/totp/reset", Map.of("reason", "Re-enroll"));
            request(403, "POST", "admins/1/totp/reset", Map.of("reason", "Self"));
            role(Role.ADMIN);
            request(403, "POST", "admins/2/totp/reset", Map.of("reason", "Denied"));
            request(403, "POST", "admins", grant);
            request(403, "DELETE", "admins", Map.of("account", 2));
            role(Role.OWNER);
            request(403, "DELETE", "admins", Map.of("account", 1));
            Assertions.assertThrows(Problem.class, () -> Operators.change(sql, null, 1, null, null));
            sql.update("INSERT INTO admin_sessions VALUES (?, ?, ?, ?)", PlayerKeys.hash(Factors.token()), 2, clock.now, clock.now);
            request(200, "DELETE", "admins", Map.of("account", 2));
            Assertions.assertEquals(0, sql.queryOne("SELECT count(*) FROM admin_sessions WHERE account_id = 2", row -> row.getInt(1)).intValue());
            Operators.change(sql, null, 2, Role.OWNER, null);
            role(Role.ADMIN);
            request(403, "POST", "admins", Map.of("account", 2, "role", "viewer"));
            for (Role role : Role.values()) {
                role(role);
                Assertions.assertEquals(role.permissions().size(), get("auth/me").getAsJsonArray("permissions").size());
                for (Role.Permission permission : Role.Permission.values())
                    Assertions.assertEquals(role.ordinal() >= permission.minimum.ordinal(), role.allows(permission));
            }
        }

        @Test
        @DisplayName("A viewer never sees peer addresses or IP ban values")
        void testViewer() {
            post("bans", Map.of("target", "ip", "value", PEER, "duration", 60, "reason", "Policy"));
            role(Role.VIEWER);
            for (String path : List.of("servers", "rooms", "rooms/1-ABCDEF", "sessions/live", "players/2", "audit", "bans"))
                Assertions.assertFalse(get(path).toString().contains(PEER), path);
            JsonObject ui = get("servers/1/ui");
            Assertions.assertFalse(ui.toString().contains("private"));
            Assertions.assertEquals("INVALID", ui.getAsJsonArray("items").get(0).getAsJsonObject().get("validation").getAsString());
            for (String path : List.of("bans", "players/2/mute", "players/2/notes", "servers/1/drain", "servers/1/notice", "rooms/1-ABCDEF/close",
                    "rooms/1-ABCDEF/members/2/kick", "admins")) request(403, "POST", path, Map.of());

            request(403, "GET", "admins", null);
            request(403, "PATCH", "settings", Map.of("maintenance", true));
        }

        @Test
        @DisplayName("Moderation requires reasons, enforces seven days and synchronizes policy")
        void testModeration() {
            role(Role.MODERATOR);
            String kick = "rooms/1-ABCDEF/members/2/kick";
            request(422, "POST", kick, Map.of());
            post(kick, Map.of("reason", "Flood"));
            Assertions.assertEquals(9, hub.last.session());
            String notice = "servers/1/notice";
            post(notice, Map.of("message", "Welcome"));
            Assertions.assertEquals(Admin.NoticeKind.INFO, hub.last.notice().kind());
            post(notice, Map.of("kind", "WARNING", "text", "é".repeat(256), "action", "server:rules"));
            Assertions.assertEquals("server:rules", hub.last.notice().action());
            Assertions.assertEquals(Admin.NoticeKind.WARNING, hub.last.notice().kind());
            request(422, "POST", notice, Map.of("text", "Missing kind"));
            request(422, "POST", notice, Map.of("kind", "INFO", "text", "x".repeat(257)));
            request(422, "POST", notice, Map.of("kind", "INFO", "text", "x", "action", "game:start"));
            request(422, "POST", notice, Map.of("kind", "OTHER", "text", "x"));
            post("players/2/notes", Map.of("note", "Review"));
            post("players/2/mute", Map.of("duration", 60, "voice", false));
            Assertions.assertTrue(hub.last.policy().limits(2, "", null).chat() > 0);
            Assertions.assertEquals(1, get("players/2").getAsJsonArray("notes").size());
            request(422, "POST", "bans", Map.of("target", "account", "value", "2", "duration", 3));
            request(403, "POST", "bans", Map.of("target", "account", "value", "2", "duration", 604801, "reason", "Flood"));
            String ban = post("bans", Map.of("target", "account", "value", "2", "duration", 604800, "reason", "Flood")).get("id").getAsString();
            Assertions.assertTrue(hub.last.policy().limits(2, "", null).banned());
            request(200, "DELETE", "bans/" + ban, Map.of("reason", "Resolved"));
            Assertions.assertFalse(hub.last.policy().limits(2, "", null).banned());
            request(403, "POST", "rooms/1-ABCDEF/close", Map.of("reason", "Maintenance"));
            request(403, "POST", "servers/1/drain", Map.of());
            String key = PlayerKeys.hash(Factors.token());
            Map<String, Object> permanent = Map.of("target", "player_key", "value", key, "permanent", true, "reason", "Review");
            request(403, "POST", "bans", permanent);
            role(Role.ADMIN);
            post("bans", permanent);
            Assertions.assertTrue(hub.last.policy().limits(0, key, null).banned());
            post("rooms/1-ABCDEF/close", Map.of("reason", "Maintenance"));
            post("servers/1/drain", Map.of());
            request(403, "PATCH", "settings", Map.of("signupsOpen", false));
            role(Role.OWNER);
            request(200, "PATCH", "settings", Map.of("signupsOpen", false, "maintenance", true, "maintenanceMessage", "Down",
                    "limits", Map.of("maxRooms", 5)));
            Assertions.assertTrue(hub.last.policy().settings().maintenance());
            Assertions.assertEquals(5, hub.last.policy().settings().maxRooms());
            Assertions.assertFalse(hub.last.policy().settings().signupsOpen());
        }

        @Test
        @DisplayName("Historical silence stays on the timeline without becoming a failure")
        void testMissingIntegrity() {
            hub.active = false;
            router.live.poll();
            long flag = sql.queryOne("SELECT id FROM telemetry_events WHERE event_type = 'INTEGRITY'", row -> row.getLong(1));
            String metric = "analytics/integrity_failures?bucket=minute";
            JsonObject summary = get(metric).getAsJsonArray("items").get(0).getAsJsonObject();
            Assertions.assertEquals("ALL", summary.get("group").getAsString());
            Assertions.assertEquals(1, summary.get("value").getAsInt());
            // Simulate pre-upgrade flags and rollups without changing the total bucket.
            sql.update("UPDATE telemetry_events SET reason = 'MISSING' WHERE id = ?", flag);
            sql.update("UPDATE telemetry_minute SET label = 'MISSING' WHERE metric = 'integrity_failures' AND dimension = 'reason'");
            JsonObject match = get("matches").getAsJsonArray("items").get(0).getAsJsonObject();
            Assertions.assertEquals("UNKNOWN", match.get("integrity").getAsString());
            Assertions.assertEquals("MISSING", match.getAsJsonArray("integrityRounds").get(0).getAsJsonObject().get("reason").getAsString());
            Assertions.assertTrue(get("fairplay/flags?source=SERVER_INTEGRITY").getAsJsonArray("items").isEmpty());
            request(404, "GET", "fairplay/flags/" + flag + "/evidence", null);
            Assertions.assertTrue(get(metric).getAsJsonArray("items").isEmpty());
            Assertions.assertTrue(get(metric + "&group=reason").getAsJsonArray("items").isEmpty());
            sql.update("UPDATE telemetry_events SET reason = 'PASS' WHERE id = ?", flag);
            Assertions.assertEquals("PASS", get("matches").getAsJsonArray("items").get(0).getAsJsonObject().get("integrity").getAsString());
        }

        @Test
        @DisplayName("A reporting-only server refuses actions, matches and rollups survive a room ending")
        void testHistory() {
            hub.active = false;
            router.live.poll();
            request(409, "POST", "servers/1/drain", Map.of());
            JsonObject match = get("matches?game=rac3-60-1&map=44&mode=2").getAsJsonArray("items").get(0).getAsJsonObject();
            Assertions.assertEquals("FAILED", get("matches/" + match.get("id").getAsString()).get("integrity").getAsString());
            long before = sql.queryOne("SELECT count(*) FROM telemetry_events", row -> row.getLong(1));
            new Dashboard(hub, storage).poll();
            Assertions.assertEquals(3, hub.after);
            Assertions.assertEquals(before, sql.queryOne("SELECT count(*) FROM telemetry_events", row -> row.getLong(1)).longValue());
            long later = System.currentTimeMillis() + 92 * Analytics.DAY;
            Analytics.rollup(sql, later, Analytics.DAY);
            for (String table : Set.of("telemetry_minute", "telemetry_hour", "telemetry_events", "player_activity"))
                Assertions.assertEquals(0, sql.queryOne("SELECT count(*) FROM " + table, row -> row.getInt(1)).intValue());
            Assertions.assertTrue(sql.queryOne("SELECT count(*) FROM admin_audit", row -> row.getInt(1)) > 0);
        }
    }

    /** A deterministic session clock leaves TOTP tests independent of wall time. */

    private static final class MutableClock extends Clock {
        long now = System.currentTimeMillis();

        /** @return UTC for every session. */

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        /**
         * @param zone Ignored for absolute deadlines.
         * @return This test clock.
         */

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        /** @return Current simulated time. */

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(now);
        }
    }

    @Nested
    @DisplayName("Embedded admin page")
    class BrowserTests {
        private String cookies = "";
        private String csrf = "";

        /** Send through the browser adapter and capture cookies as a browser would. */

        private String exchange(int status, String path, Object fields, boolean web) {
            EmbeddedChannel channel = new EmbeddedChannel(new HttpHandler(router, Runnable::run, new java.util.concurrent.Semaphore(2), web));
            HttpMethod method = fields == null ? HttpMethod.GET : HttpMethod.POST;
            String body = fields == null ? "" : Router.json.toJson(fields);
            DefaultFullHttpRequest req = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, method, path,
                    Unpooled.copiedBuffer(body, java.nio.charset.StandardCharsets.UTF_8));
            req.headers().set("Content-Type", "application/json").set("Cookie", cookies).set("X-OpenRAC-Admin", "1");
            if (!csrf.isEmpty()) req.headers().set("X-CSRF-Token", csrf);

            channel.writeInbound(req);
            FullHttpResponse response = channel.readOutbound();
            try {
                Assertions.assertEquals(status, response.status().code(), path);
                Assertions.assertTrue(response.headers().get("Content-Security-Policy").contains("frame-ancestors 'none'"));
                Assertions.assertEquals("no-store", response.headers().get("Cache-Control"));
                String cookie = response.headers().get("Set-Cookie");
                if (cookie != null) {
                    Assertions.assertTrue(cookie.contains("Secure; HttpOnly; SameSite=Strict"));
                    cookies += (cookies.isEmpty() ? "" : "; ") + cookie.split(";", 2)[0];
                }
                return response.content().toString(java.nio.charset.StandardCharsets.UTF_8);
            } finally {
                response.release();
                channel.finishAndReleaseAll();
            }
        }

        private JsonObject browser(int status, String path, Object fields) {
            return JsonParser.parseString(exchange(status, "/admin/api/" + path, fields, true)).getAsJsonObject();
        }

        @Test
        @DisplayName("The panel uses local scripts, a session-bound CSRF token and API grants")
        void testPanel() {
            Assertions.assertTrue(exchange(200, "/admin/", null, true).contains("/admin/admin.js"));
            String script = exchange(200, "/admin/admin.js", null, true);
            for (String sink : List.of("innerHTML", "outerHTML", "insertAdjacentHTML", "document.write", "localStorage", "sessionStorage"))
                Assertions.assertFalse(script.contains(sink));
            exchange(404, "/admin/../admin.js", null, true);
            Map<String, String> credentials = Map.of("username", "Operator", "password", password);
            browser(403, "auth/login", credentials);
            String anonymous = JsonParser.parseString(exchange(200, "/admin/csrf", null, true)).getAsJsonObject().get("csrf").getAsString();
            csrf = anonymous;
            JsonObject challenge = browser(200, "auth/login", credentials);
            JsonObject signed = browser(200, "auth/totp/setup", Map.of("challenge", challenge.get("challenge").getAsString(),
                    "code", Factors.code(seed(challenge), clock.millis() / 30_000)));
            Assertions.assertFalse(signed.has("token"));
            Assertions.assertEquals(10, signed.getAsJsonArray("recoveryCodes").size());
            browser(403, "auth/logout", Map.of());
            csrf = signed.get("csrf").getAsString();
            Assertions.assertNotEquals(anonymous, csrf);
            Assertions.assertEquals("owner", browser(200, "auth/me", null).get("role").getAsString());
            exchange(401, "/v1/auth/me", null, false);
            role(Role.VIEWER);
            browser(403, "reports", null);
            browser(403, "events/stream?chat=true", null);
            browser(403, "players/2/mute", Map.of("duration", 60));
            browser(200, "auth/logout", Map.of());
            browser(401, "auth/me", null);
        }

        @Test
        @DisplayName("Browser projection preserves long ids and readable evidence")
        void testProjection() {
            Panel panel = new Panel(new io.netty.handler.codec.http.DefaultHttpHeaders());
            String payload = Router.json.toJson(Map.of("account", 999999999999999999L,
                    "items", List.of(Map.of("digest", "hash", "record", "AA=="))));
            Panel.Asset asset = panel.response("/v1/reports", new Router.Response(200, payload));
            JsonObject body = JsonParser.parseString(new String(asset.bytes(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            Assertions.assertTrue(body.getAsJsonPrimitive("account").isString());
            Assertions.assertEquals("999999999999999999", body.get("account").getAsString());
            Assertions.assertEquals("Unknown receipt", body.getAsJsonArray("items").get(0).getAsJsonObject().get("description").getAsString());
        }

        @Test
        @DisplayName("Tabs share one sampler and only opted-in channels receive live chat")
        void testStreamLifetime() throws Exception {
            EmbeddedChannel overview = new EmbeddedChannel();
            EmbeddedChannel messages = new EmbeddedChannel();
            java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch resume = new java.util.concurrent.CountDownLatch(1);
            try (java.util.concurrent.ScheduledThreadPoolExecutor executor = new java.util.concurrent.ScheduledThreadPoolExecutor(1)) {
                // Hold the worker so the queue count is deterministic.
                executor.setRemoveOnCancelPolicy(true);
                executor.submit(() -> {
                    started.countDown();
                    resume.await();
                    return null;
                });
                try {
                    started.await();
                    router.live.pulse.configure(executor, null, false);
                    Assertions.assertEquals(0, executor.getQueue().size());
                    router.live.subscribe(overview, "viewer", false);
                    router.live.subscribe(messages, "operator", true);
                    Assertions.assertEquals(1, executor.getQueue().size());
                    router.live.chat(new LiveFeed.Line("Player", "", 0, "<b>hello</b>"));
                    Assertions.assertEquals(1, overview.outboundMessages().size());
                    Assertions.assertEquals(2, messages.outboundMessages().size());
                    messages.finishAndReleaseAll();
                    Assertions.assertFalse(router.live.watchingChat());
                    Assertions.assertEquals(1, executor.getQueue().size());
                    overview.finishAndReleaseAll();
                    Assertions.assertEquals(0, executor.getQueue().size());
                    Assertions.assertFalse(router.live.watching());
                } finally {
                    router.live.pulse.stop();
                    resume.countDown();
                    overview.finishAndReleaseAll();
                    messages.finishAndReleaseAll();
                }
            }
        }

        @Test
        @DisplayName("Private metrics require opt-in and count each committed event once")
        void testMetrics() {
            exchange(404, "/metrics", null, false);
            try (java.util.concurrent.ScheduledExecutorService executor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor()) {
                router.live.pulse.configure(executor, null, true);
                router.live.poll();
                router.live.poll();
                String result = exchange(200, "/metrics", null, false);
                Assertions.assertTrue(result.contains("openrac_players 1\n"));
                Assertions.assertTrue(result.contains("openrac_games 1\n"));
                Assertions.assertTrue(result.contains("openrac_drops_total 5\n"));
                Assertions.assertTrue(result.contains("openrac_flags_total 1\n"));
                Assertions.assertFalse(result.contains(PEER));
                exchange(404, "/metrics", null, true);
                router.live.pulse.stop();
            }
        }
    }

    /** A server that reports one player, closes its match, then disables actions. */

    private static final class FakeHub implements HubLink {
        boolean active = true;
        long after;
        Admin.Command last;

        /**
         * @param request Exact registration requested.
         * @return Untrusted file containing a private block.
         */

        @Override
        public Admin.Menus menus(Admin.MenuRequest request) {
            Assertions.assertEquals("boot", request.boot());
            Assertions.assertEquals(1, request.server());
            String file = Router.json.toJson(Map.of("schema", 1, "server", Map.of("notices", Map.of("help", "private"))));
            return new Admin.Menus(List.of(new Admin.Menu("rac3", "FILE", "VALID", 0, file)), false);
        }

        /**
         * @param request Simulated primary operation.
         * @return Metadata or a stale revision refusal.
         */

        @Override
        public Admin.SocialReply social(Admin.SocialRequest request) {
            // Revision two belongs to a different candidate.
            if (request.revision() > 1) return new Admin.SocialReply("STALE_REVISION");

            return new Admin.SocialReply("OK", List.of(new Admin.Clan(2, "Bolts", 1, 2, List.of(2L), 0, "")),
                    List.of(new Admin.Recovery(2, 1, "WAITING", "TRUSTEES", 3, Instant.now().toString(), null, null)),
                    List.of(new Admin.Mirror(PlayerKeys.hash("mirror"), "UNKNOWN", 0, null, null, 0)));
        }

        /**
         * @param after Last ingested event sequence.
         * @return Two events only on the first poll.
         */

        @Override
        public Admin.Snapshot snapshot(long after) {
            this.after = after;
            long now = System.currentTimeMillis();
            Admin.Room room = new Admin.Room("ABCDEF", "rac3-60-1", 44, 2, 9, 1, MatchState.STARTED, 8, "", "", now - 5000);
            Admin.Member player = new Admin.Member(9, 2, "Player", PEER, "", "1", "", DiscRegion.PAL, "NONE", room.code(), now, now, 7, 1, true, 8, 2,
                    10, 8, Map.of("INVALID", 5L), "MISMATCH", 3, 2, 1, false);
            Admin.Report report = new Admin.Report(100, 1, false, List.of(player), active ? List.of(room) : List.of(), List.of());
            Admin.Server server = new Admin.Server(1, "Test", "LOCAL", PEER, 7770, "1", Admin.TELEMETRY_V1 | Admin.UI_DESCRIPTIONS | (active ? Admin.ACTIONS : 0), false, 1, 1, now, report);
            List<Admin.Entry> events = List.of(
                    new Admin.Entry(1, 1, new Admin.Event(Admin.Kind.REFUSAL, room.code(), 2, 9, "INVALID", "OTHER", 5, 0, now)),
                    new Admin.Entry(2, 1, new Admin.Event(Admin.Kind.INTEGRITY, room.code(), 2, 9, "MISMATCH", "", 1, 1, now)));
            if (!active && after == 2) {
                Admin.Completed match = new Admin.Completed(room.game(), room.map(), room.mode(), 60_000, List.of(new Admin.Participant(2, "Player")));
                events = List.of(new Admin.Entry(3, 1, new Admin.Event(Admin.Kind.ROOM, room.code(), 2, 9, "COMPLETED", "", 1, 0, now, match)));
            } else if (after > 0) events = List.of();
            return new Admin.Snapshot("boot", List.of(server), List.of(), events);
        }

        /**
         * @param command Captured operation.
         * @return A positive acknowledgement.
         */

        @Override
        public String execute(Admin.Command command) {
            last = command;
            return "OK";
        }

        /** No network resources are held. */

        @Override
        public void close() {}
    }
}
