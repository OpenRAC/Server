package com.openrac.api;

import at.favre.lib.crypto.bcrypt.BCrypt;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.TestKeys;
import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.accounts.PostgresAccountStore;
import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.accounts.identity.Directory;
import com.openrac.hub.admin.AdminController;
import com.openrac.hub.admin.Policies;
import com.openrac.hub.database.Database;
import com.openrac.hub.database.Sql;
import com.openrac.hub.stats.MemoryStatsStore;
import com.openrac.hub.stats.PostgresStatsStore;
import com.openrac.hub.stats.StatsController;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.GameResult;
import com.openrac.net.packets.model.Roles;
import com.openrac.net.packets.model.WebNetwork;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Browser requests exercise the actual directory and both authentication domains. */

@DisplayName("Website accounts")
class WebTests {
    private static final String ORIGIN = "http://localhost:3000";
    private final MemoryAccountStore accounts = new MemoryAccountStore();
    private final String password = Factors.token();
    private long now = System.currentTimeMillis() / 1000;
    private Storage storage;
    private Directory directory;
    private Router router;
    private List<String> fixtures;
    private List<Admin.Server> servers = List.of();
    private String bearer = "";
    private String address = "192.0.2.14";

    @BeforeEach
    void prepare() throws Exception {
        AccountController.setStore(accounts);
        StatsController.setStore(new MemoryStatsStore());
        directory = new Directory(accounts, TestKeys.create());
        fixtures = new String(getClass().getResourceAsStream("/public-records.txt").readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        storage = new Storage("", "", "");
        router = new Router(storage, TestKeys.create(), new Link(), Clock.systemUTC());
    }

    @AfterEach
    void close() {
        storage.close();
        directory.getLog().close();
    }

    private JsonObject request(int status, String method, String path, Object body) {
        String route = path.startsWith("/") ? path : "/web/" + path;
        Router.Response result = router.handle(method, "/v1" + route, address, bearer, true,
                body == null ? "" : Router.json.toJson(body), true, ORIGIN);
        Assertions.assertEquals(status, result.status(), method + " " + path);
        return JsonParser.parseString(result.body()).getAsJsonObject();
    }

    private JsonObject get(String path) {
        return request(200, "GET", path, null);
    }

    private JsonObject post(String path, Object body) {
        return request(200, "POST", path, body);
    }

    private Map<String, String> registration(String name, String secret) {
        String challenge = get("names/" + name).get("challenge").getAsString();
        int work = 0;
        while (!PlayerKeys.hash(challenge + ":" + work).startsWith("0000")) work++;
        return Map.of("name", name, "password", secret, "challenge", challenge, "work", Integer.toString(work));
    }

    private JsonObject register(String name) {
        JsonObject result = post("register", registration(name, password));
        bearer = "Bearer " + result.get("token").getAsString();
        return result;
    }

    private void bind() {
        directory.request("apply:" + fixtures.get(0), "", now);
        directory.request("apply:" + fixtures.get(2), password, now);
    }

    @Nested
    @DisplayName("Authentication and lifetime")
    class AuthenticationTests {
        @Test
        @DisplayName("PostgreSQL keeps the same website account, key and scoreboard across restart")
        void testDatabaseBinding() throws Exception {
            String url = System.getenv("TEST_DATABASE_URL");
            Assumptions.assumeTrue(url != null && !url.isBlank());
            String user = System.getenv().getOrDefault("TEST_DATABASE_USER", "openrac");
            String pass = System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", "");
            String schema = "website_" + UUID.randomUUID().toString().replace("-", "");
            String isolated = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
            ServerKey issuer = TestKeys.create();
            try (Database main = new Database(url, user, pass, 2)) {
                Sql root = new Sql(main.getPool());
                root.update("CREATE SCHEMA " + schema);
                try (Database hub = new Database(isolated, user, pass, 2)) {
                    Sql writer = new Sql(hub.getPool());
                    PostgresAccountStore store = new PostgresAccountStore(writer);
                    close();
                    directory = new Directory(store, issuer);
                    storage = new Storage(isolated, user, pass);
                    router = new Router(storage, issuer, new Link(), Clock.systemUTC());
                    register("Nick");
                    long account = store.find("Nick").id();
                    Assertions.assertNotNull(store.binding(account));
                    bind();
                    Assertions.assertNull(store.binding(account));
                    Assertions.assertNull(store.find("Nick").passwordHash());
                    new PostgresStatsStore(writer).recordGame("LOCAL", "Test", new GameResult("rac3-60-1", "Match", 2, 44, 10, 1,
                            List.of(new GameResult.Player(account, "Nick", 0, 1, 2, 4, false))));
                    close();
                    directory = new Directory(new PostgresAccountStore(writer), issuer);
                    storage = new Storage(isolated, user, pass);
                    router = new Router(storage, issuer, new Link(), Clock.systemUTC());
                    Assertions.assertTrue(get("me").get("keyBound").getAsBoolean());
                    Assertions.assertEquals(account, store.find("Nick").id());
                    Assertions.assertEquals(1, get("leaderboards/deathmatch").getAsJsonArray("items").size());
                    Assertions.assertEquals(1, get("me/matches").getAsJsonArray("items").size());
                    post("login", Map.of("name", "Nick", "password", password));
                    register("River");
                    long river = store.find("River").id();
                    Admin.WebRequest stale = new Admin.WebRequest(Admin.WebOp.DELETE, river, 0, "", "River");
                    Assertions.assertNotEquals("ok", directory.web(stale, now).result());
                    Assertions.assertNotNull(store.find("River"));
                    post("me/name", Map.of("name", "RiverTwo"));
                    request(200, "DELETE", "me", Map.of("password", password));
                    Assertions.assertNull(store.find("RiverTwo"));
                    Assertions.assertEquals(1, writer.queryOne("SELECT count(*) FROM web_credentials", row -> row.getInt(1)).intValue());
                    Assertions.assertEquals(2, store.holds().size());
                    register("Cedar");
                    Operators.change(storage.sql, null, store.find("Cedar").id(), Role.VIEWER, null);
                    register("Moss");
                    writer.update("INSERT INTO player_stats(account_id, family, games) VALUES (?, 'test', 1)", store.find("Moss").id());
                    register("Maple");
                    writer.update("""
                            INSERT INTO bans(id,target,subject,reason,actor,issued,expires) VALUES ('test','ACCOUNT',?,'test',1,0,1)
                            """, Long.toString(store.find("Maple").id()));
                    address = "192.0.2.32";
                    register("Ember");
                    Instant deadline = Instant.parse(get("me").get("nameReservedUntil").getAsString());
                    directory.expireReservations(deadline.minusMillis(1));
                    Assertions.assertNotNull(store.find("Ember"));
                    directory.expireReservations(deadline.plusMillis(1));
                    Assertions.assertNull(store.find("Ember"));
                    Assertions.assertEquals("free", directory.check("Ember", "", deadline.getEpochSecond()));
                    request(401, "GET", "me", null);
                    for (String saved : List.of("Nick", "Cedar", "Moss", "Maple")) Assertions.assertNotNull(store.find(saved));
                } finally {
                    root.update("DROP SCHEMA " + schema + " CASCADE");
                }
            }
        }

        @Test
        @DisplayName("Origin, work, spelling, common passwords, cooldown and deletion")
        void testReservation() {
            for (String origin : List.of("", "null", "https://wrong.example"))
                Assertions.assertEquals(403, router.handle("POST", "/v1/web/login", "local", "", true, "{}", true, origin).status());
            Assertions.assertEquals("invalid", get("names/Server").get("status").getAsString());
            Assertions.assertEquals("free", get("names/Test%20One").get("status").getAsString());
            request(422, "POST", "register", Map.of("name", "Nick", "password", password, "challenge", "x", "work", "0"));
            for (String weak : List.of("password123", "short"))
                request(422, "POST", "register", registration("Nick", weak));

            Map<String, String> registration = registration("Nick", password);
            JsonObject result = post("register", registration);
            request(422, "POST", "register", registration);
            bearer = "Bearer " + result.get("token").getAsString();
            Assertions.assertNull(accounts.find("Nick").passwordHash());
            Assertions.assertEquals("close", get("names/N1ck").get("status").getAsString());
            Assertions.assertEquals("taken", directory.check("nick", "", now));
            Assertions.assertFalse(get("me").get("keyBound").getAsBoolean());
            Assertions.assertTrue(get("me").has("nameReservedUntil"));
            post("me/name", Map.of("name", "River"));
            Assertions.assertEquals("River", get("me").get("name").getAsString());
            request(409, "POST", "me/name", Map.of("name", "Next"));
            post("me/name", Map.of("name", "Nick"));
            request(409, "POST", "me/name", Map.of("name", "River"));
            Assertions.assertEquals("Nick", get("me").get("name").getAsString());
            request(401, "DELETE", "me", Map.of("password", "wrong"));
            request(200, "DELETE", "me", Map.of("password", password));
            request(401, "GET", "me", null);
            Assertions.assertNull(accounts.find("Nick"));
            Assertions.assertEquals("taken", directory.check("River", "", now));
            Assertions.assertEquals("free", directory.check("River", "", now + 31 * 86400));
        }

        @Test
        @DisplayName("A full approval table drops the earliest code and retains its neighbours")
        void testApprovalCapacity() {
            String digest = PlayerKeys.hash("network");
            for (int i = 0; i <= 4096; i++) {
                String code = Factors.base32(java.nio.ByteBuffer.allocate(5).putInt(i).array());
                String value = code + ":" + digest + ":" + ORIGIN;
                Admin.WebRequest start = new Admin.WebRequest(Admin.WebOp.START, 0, 0, value, PlayerKeys.hash("poll" + i));
                Assertions.assertEquals("ok", directory.web(start, now).result());
            }
            Admin.WebRequest first = new Admin.WebRequest(Admin.WebOp.POLL, 0, 0, "", PlayerKeys.hash("poll0"));
            Admin.WebRequest second = new Admin.WebRequest(Admin.WebOp.POLL, 0, 0, "", PlayerKeys.hash("poll1"));
            Assertions.assertEquals("expired", directory.web(first, now).result());
            Assertions.assertEquals("pending", directory.web(second, now).result());
            Assertions.assertEquals("expired", directory.web(second, now + 120).result());
        }

        @Test
        @DisplayName("Browser network vectors use code-bound HMAC over IPv4 /24 and IPv6 /64")
        void testNetworkVectors() {
            String key = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f";
            Assertions.assertEquals("6db19cf77bc9cf5d4bfab69dd8e6f979c99c12c3a50e9d354047ecc996d0a629",
                    WebNetwork.digest(key, "ABCDEFGH", InetAddress.ofLiteral("192.0.2.123").getAddress()));
            Assertions.assertEquals("9e4192b2f77db6036efa246da0f636ca97f88b89c68f3e42f08268687865091f",
                    WebNetwork.digest(key, "ABCDEFGH", InetAddress.ofLiteral("2001:db8::abcd").getAddress()));
            address = "2001:db8::1";
            String code = post("login/launcher", Map.of()).get("code").getAsString();
            String ask = "web:" + code;
            String near = directory.request(ask, "", now, InetAddress.ofLiteral("2001:db8::ffff"));
            Assertions.assertTrue(near.endsWith(":near:" + (now + 120)));
            Assertions.assertEquals(near.replace(":near:", ":far:"), directory.request(ask, "", now, InetAddress.ofLiteral("2001:db8:0:1::1")));
            Assertions.assertEquals("invalid", directory.web(new Admin.WebRequest(Admin.WebOp.START, 0, 0, "ABCDEFGH:" + ORIGIN, key), now).result());
        }

        @Test
        @DisplayName("Only a current device can redeem the browser-bound challenge once")
        void testLauncher() throws Exception {
            register("Nick");
            long id = accounts.find("Nick").id();
            bind();
            Assertions.assertEquals(id, accounts.find("Nick").id());
            Assertions.assertTrue(get("me").get("keyBound").getAsBoolean());
            Assertions.assertFalse(get("me").has("nameReservedUntil"));
            Assertions.assertEquals(1, get("me/devices").getAsJsonArray("items").size());
            Assertions.assertThrows(IllegalArgumentException.class, WebTests.this::bind);
            Assertions.assertTrue(post("me/name", Map.of("name", "River")).has("link"));
            JsonObject start = post("login/launcher", Map.of());
            String path = "login/launcher/" + start.get("id").getAsString();
            String code = start.get("code").getAsString();
            Assertions.assertEquals("expired", get(path).get("status").getAsString());
            bearer = "Bearer " + start.get("pollToken").getAsString();
            Assertions.assertEquals("pending", get(path).get("status").getAsString());
            InetAddress launcher = InetAddress.ofLiteral("192.0.2.251");
            InetAddress other = InetAddress.ofLiteral("192.0.3.1");
            String message = directory.request("web:" + code, "", now, launcher);
            Assertions.assertEquals(7, message.split(":").length);
            Assertions.assertEquals("near", message.split(":")[5]);
            Assertions.assertEquals(message.replace(":near:", ":far:"), directory.request("web:" + code, "", now, other));
            Assertions.assertTrue(message.contains(java.util.HexFormat.of().formatHex(ORIGIN.getBytes(StandardCharsets.UTF_8))));
            Change record = Change.read(fixtures.getFirst());
            ServerKey device = TestKeys.fixture(11, record.value());
            String fields = ":" + record.root() + ":" + device.publicKey();
            String signature = device.sign((message + fields).getBytes(StandardCharsets.UTF_8));
            String answer = "web:" + code + fields + ":";
            Assertions.assertThrows(IllegalArgumentException.class, () -> directory.request(answer + "0".repeat(128), "", now));
            Assertions.assertThrows(IllegalArgumentException.class, () -> directory.request(answer + signature, "", now, other));
            Assertions.assertEquals("ok", directory.request(answer + signature, "", now, launcher));
            Assertions.assertThrows(IllegalArgumentException.class, () -> directory.request(answer + signature, "", now, launcher));
            JsonObject approved = get(path);
            Assertions.assertEquals("approved", approved.get("status").getAsString());
            Assertions.assertEquals("expired", get(path).get("status").getAsString());
            bearer = "Bearer " + approved.get("token").getAsString();
            Assertions.assertEquals("launcher_required", request(200, "DELETE", "me", Map.of()).get("status").getAsString());
            String fresh = Factors.token();
            post("password", Map.of("newPassword", fresh));
            request(401, "GET", "me", null);
            post("login", Map.of("name", "Nick", "password", fresh));
            Assertions.assertNull(accounts.find("Nick").passwordHash());
        }

        @Test
        @DisplayName("Password rotation and single-use recovery end previous sessions")
        void testRecovery() {
            JsonObject first = register("River");
            String code = first.getAsJsonArray("recoveryCodes").get(0).getAsString();
            Assertions.assertEquals(10, first.getAsJsonArray("recoveryCodes").size());
            JsonObject other = post("login", Map.of("name", "river", "password", password));
            Assertions.assertEquals(2, get("me/sessions").getAsJsonArray("items").size());
            request(200, "DELETE", "me/sessions", Map.of());
            String original = bearer;
            bearer = "Bearer " + other.get("token").getAsString();
            request(401, "GET", "me", null);
            bearer = original;
            request(401, "POST", "password", Map.of("newPassword", Factors.token()));
            request(401, "POST", "recovery-codes", Map.of("password", "wrong"));
            JsonObject next = post("password", Map.of("oldPassword", password, "newPassword", Factors.token()));
            request(401, "GET", "me", null);
            Map<String, String> reset = Map.of("name", "River", "newPassword", password, "code", code);
            JsonObject recovered = post("password/reset", reset);
            request(401, "POST", "password/reset", reset);
            bearer = "Bearer " + next.get("token").getAsString();
            request(401, "GET", "me", null);
            bearer = "Bearer " + recovered.get("token").getAsString();
            Assertions.assertEquals(10, post("recovery-codes", Map.of("password", password)).getAsJsonArray("recoveryCodes").size());
            String export = get("me/export").toString();
            Assertions.assertFalse(export.contains(password) || export.contains(code) || export.contains("token"));
            post("logout", Map.of());
            request(401, "GET", "me", null);
        }

        @Test
        @DisplayName("A successful login renews an unbound name for 60 days and expiry leaves no hold")
        void testIdleNames() {
            register("River");
            Instant deadline = Instant.ofEpochSecond(now + 60L * 86400);
            Assertions.assertEquals(deadline, Instant.parse(get("me").get("nameReservedUntil").getAsString()));
            now += 86400;
            post("login", Map.of("name", "River", "password", password));
            Assertions.assertEquals(deadline.plusSeconds(86400), Instant.parse(get("me").get("nameReservedUntil").getAsString()));
            directory.expireReservations(deadline);
            Assertions.assertNotNull(accounts.find("River"));
            request(401, "POST", "login", Map.of("name", "River", "password", "wrong"));
            directory.expireReservations(deadline.plusSeconds(86400));
            Assertions.assertNull(accounts.find("River"));
            Assertions.assertEquals("free", directory.check("River", "", now));
            Assertions.assertEquals("free", directory.check("R1ver", "", now));
            Assertions.assertTrue(accounts.holds().isEmpty());
            request(401, "GET", "me", null);
        }

        @Test
        @DisplayName("A memory role or ban protects a reservation before the policy broadcast arrives")
        void testRetentionBeforeBroadcast() {
            register("Cedar");
            register("Moss");
            register("River");
            Operators.change(storage.sql, null, 1, Role.OWNER, null);
            String token = Factors.token();
            long time = System.currentTimeMillis();
            storage.sql.update("INSERT INTO admin_sessions VALUES (?, 1, ?, ?)", PlayerKeys.hash(token), time, time);
            bearer = "Bearer " + token;
            request(200, "PUT", "/admins", Map.of("account", 2, "role", "viewer"));
            post("/bans", Map.of("target", "ACCOUNT", "value", "3", "reason", "Review", "duration", 60));
            directory.expireReservations(Instant.ofEpochSecond(now + 61L * 86400));
            Assertions.assertNotNull(accounts.find("Moss"));
            Assertions.assertNotNull(accounts.find("River"));
        }

        @Test
        @DisplayName("Idle sweeps preserve bindings, staff, sanctions and results and progress in small pages")
        void testProtectedNames() {
            register("Nick");
            bind();
            register("Cedar");
            Operators.change(storage.sql, null, 2, Role.VIEWER, null);
            register("Moss");
            storage.sql.update("INSERT INTO bans(id,target,subject,reason,actor,issued,expires) VALUES ('test','ACCOUNT','3','reason',1,0,1)");
            register("Maple");
            StatsController.memory().recordGame("LOCAL", "Test", new GameResult("rac3-60-1", "Match", 2, 44, 10, 1,
                    List.of(new GameResult.Player(4, "Maple", 0, 1, 2, 4, false))));
            AdminController.install(Policies.command(storage.sql, true));
            try {
                for (int n = 0; n < 40; n++) accounts.register("Extra" + n, "unused");
                Instant later = Instant.ofEpochSecond(now + 61L * 86400);
                directory.expireReservations(later);
                Assertions.assertNull(accounts.find("Extra0"));
                Assertions.assertNotNull(accounts.find("Extra39"));
                directory.expireReservations(later);
                Assertions.assertNull(accounts.find("Extra39"));
                for (String saved : List.of("Nick", "Cedar", "Moss", "Maple")) Assertions.assertNotNull(accounts.find(saved));
            } finally {
                AdminController.install(Policies.command(storage.sql));
            }
        }

        @Test
        @DisplayName("Five successful registrations per day share an IPv6 network")
        void testDailyRegistrations() {
            address = "2001:db8::1";
            request(422, "POST", "register", registration("River", "short"));
            for (String name : List.of("Nick", "Moss", "Clank", "River", "Maple")) register(name);
            address = "2001:db8::2";
            request(429, "POST", "register", registration("Cedar", password));
            Assertions.assertNull(accounts.find("Cedar"));
            address = "2001:db8:0:1::2";
            register("Cedar");
        }

        @Test
        @DisplayName("A registration ticket is single use, address bound and rate limited")
        void testBrowserLimits() {
            Map<String, String> attempt = registration("River", password);
            Assertions.assertEquals(422, router.handle("POST", "/v1/web/register", "192.0.2.15", "", false,
                    Router.json.toJson(attempt), true, ORIGIN).status());
            for (int n = 0; n < 8; n++) request(422, "POST", "register", attempt);
            request(429, "POST", "register", attempt);
            for (int n = 0; n < 40; n++) request(401, "POST", "password/reset", Map.of("name", "Nobody" + n, "code", "absent"));
            request(429, "POST", "password/reset", Map.of("name", "River", "code", "absent"));
            request(401, "POST", "login", Map.of("name", "River", "password", password));
            Assertions.assertNull(accounts.find("River"));
        }

        @Test
        @DisplayName("An unapproved launcher poll never waits on an operator transaction")
        void testPendingPoll() {
            JsonObject start = post("login/launcher", Map.of());
            bearer = "Bearer " + start.get("pollToken").getAsString();
            storage.sql.transaction(tx -> {
                Operators.lock(tx);
                Assertions.assertEquals("pending", get("login/launcher/" + start.get("id").getAsString()).get("status").getAsString());
            });
        }

        @Test
        @DisplayName("Two active hashes and four waiters leave no room for another request")
        void testHashQueue() throws Exception {
            Passwords budget = new Passwords(2);
            CountDownLatch release = new CountDownLatch(1);
            CountDownLatch started = new CountDownLatch(6);
            List<Thread> workers = new ArrayList<>();
            try {
                for (int n = 0; n < 6; n++) workers.add(Thread.startVirtualThread(() -> budget.run(() -> {
                    started.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    return true;
                })));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (workers.stream().anyMatch(t -> t.getState() == Thread.State.RUNNABLE) && System.nanoTime() < deadline) Thread.sleep(2);
                Assertions.assertEquals(4, started.getCount());
                Assertions.assertEquals(429, Assertions.assertThrows(Problem.class, () -> budget.run(() -> true)).status);
            } finally {
                release.countDown();
                for (Thread worker : workers) worker.join();
            }
            Assertions.assertTrue(budget.run(() -> true));
        }

        private boolean hashing(Thread thread) {
            return Arrays.stream(thread.getStackTrace()).anyMatch(frame -> frame.getClassName().startsWith("at.favre.lib.crypto.bcrypt."));
        }

        @Test
        @DisplayName("Staff writes proceed during concurrent panel and player bcrypt checks and stale proofs fail")
        void testHashConcurrency() throws Exception {
            register("River");
            accounts.create("Clank", null);
            String rotated = WebAuth.hash(Factors.token());
            String verifier = BCrypt.withDefaults().hashToString(13, password.toCharArray());
            accounts.password(1, verifier);
            storage.sql.update("UPDATE web_credentials SET password_hash = ?", verifier);
            Operators.change(storage.sql, null, 1, Role.OWNER, null);
            String admin = Factors.token();
            long issued = System.currentTimeMillis();
            storage.sql.update("INSERT INTO admin_sessions VALUES (?, 1, ?, ?)", PlayerKeys.hash(admin), issued, issued);
            List<Thread> workers = new ArrayList<>();
            List<FutureTask<Router.Response>> results = new ArrayList<>();
            try {
                for (int i = 0; i < 4; i++) {
                    boolean panel = i % 2 == 0;
                    String path = panel ? "/v1/auth/login" : "/v1/web/login";
                    String body = Router.json.toJson(Map.of(panel ? "username" : "name", "River", "password", password));
                    FutureTask<Router.Response> task = new FutureTask<>(() -> router.handle("POST", path, address, "", true, body, true, ORIGIN));
                    results.add(task);
                    workers.add(Thread.startVirtualThread(task));
                }
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (workers.stream().filter(this::hashing).count() < 2 && System.nanoTime() < deadline) Thread.sleep(2);
                Assertions.assertTrue(workers.stream().anyMatch(this::hashing));
                bearer = "Bearer " + admin;
                post("/players/2/notes", Map.of("note", "Review"));
                Assertions.assertTrue(workers.stream().filter(this::hashing).count() >= 2);
                storage.sql.update("UPDATE web_credentials SET password_hash = ?", rotated);
                for (FutureTask<Router.Response> result : results) Assertions.assertEquals(401, result.get(5, TimeUnit.SECONDS).status());
            } finally {
                for (Thread worker : workers) worker.join();
            }
        }

        @Test
        @DisplayName("Eviction respects expiry even after a read or replacement")
        void testEviction() {
            ExpiringTable<String> table = new ExpiringTable<>(2, 100);
            table.put("first", "a", 0);
            table.put("second", "b", 1);
            Assertions.assertEquals("a", table.get("first", 2));
            table.put("third", "c", 3);
            Assertions.assertNull(table.get("first", 3));
            Assertions.assertEquals("b", table.get("second", 3));
            table.put("second", "d", 4);
            Assertions.assertNull(table.get("third", 103));
            Assertions.assertEquals("d", table.remove("second", 103));
            Assertions.assertNull(table.get("second", 103));
        }

        @Test
        @DisplayName("Full puzzle and address tables still serve a new visitor")
        void testCapacity() {
            WebAuth web = new WebAuth(storage, new Link(), router.live, Clock.systemUTC());
            for (int n = 0; n <= 20000; n++) {
                String peer = "192.0." + (n / 256) + "." + (n % 256);
                Input input = new Input("GET", "/v1/web/names/River", peer, "", false, "");
                Assertions.assertTrue(((Map<?, ?>) web.prepare(input).apply(storage.sql)).containsKey("challenge"));
            }
        }

        @Test
        @DisplayName("IPv6 peers share website tickets and limits while audit keeps the full address")
        void testIpv6Browser() {
            address = "2001:db8::1";
            Map<String, String> ticket = registration("River", password);
            address = "2001:db8::2";
            post("register", ticket);
            Assertions.assertEquals(address, storage.sql.queryOne("SELECT client_ip FROM admin_audit WHERE action = 'WEB_REGISTER'", row -> row.getString(1)));
            for (int n = 0; n < 10; n++) {
                address = "2001:db8::" + n;
                request(401, "POST", "password/reset", Map.of("name", "River", "code", "absent"));
            }
            address = "2001:db8::99";
            request(429, "POST", "password/reset", Map.of("name", "River", "code", "absent"));
            address = "2001:db8:0:1::1";
            request(401, "POST", "password/reset", Map.of("name", "River", "code", "absent"));
        }

        @Test
        @DisplayName("The panel charges failures to the whole IPv6 subscriber")
        void testIpv6Panel() {
            Map<String, String> attempt = Map.of("challenge", "missing", "code", "bad");
            for (int n = 0; n < 30; n++) {
                address = "2001:db8::" + n;
                request(401, "POST", "/auth/totp", attempt);
            }
            address = "2001:db8::99";
            request(429, "POST", "/auth/totp", attempt);
            for (String other : List.of("2001:db8:0:1::1", "192.0.2.1", "192.0.2.2")) {
                address = other;
                request(401, "POST", "/auth/totp", attempt);
            }
        }

        @Test
        @DisplayName("Success clears a pair and password failures never block recovery or another address")
        void testFailureWindows() {
            String code = register("River").getAsJsonArray("recoveryCodes").get(0).getAsString();
            Map<String, String> valid = Map.of("name", "river", "password", password);
            Map<String, String> wrong = Map.of("name", "River", "password", "wrong");
            for (int n = 0; n < 9; n++) request(401, "POST", "login", wrong);
            for (int n = 0; n < 11; n++) post("login", valid);
            for (int n = 0; n < 10; n++) request(401, "POST", "login", wrong);
            request(429, "POST", "login", valid);
            address = "192.0.2.15";
            post("login", valid);
            address = "192.0.2.14";
            request(429, "POST", "login", valid);
            post("password/reset", Map.of("name", "River", "code", code, "newPassword", Factors.token()));
        }

        @Test
        @DisplayName("Recovery stops at 100 failures on a name across addresses")
        void testDistributedFailures() {
            Map<String, String> attempt = Map.of("name", "River", "code", "absent");
            for (int n = 0; n < 100; n++) {
                address = "192.0.2." + n;
                request(401, "POST", "password/reset", attempt);
            }
            address = "192.0.2.111";
            request(429, "POST", "password/reset", attempt);
            request(401, "POST", "login", Map.of("name", "River", "password", password));
        }

        @Test
        @DisplayName("A session cannot bypass confirmation failures by changing its address")
        void testConfirmationLimit() {
            register("River");
            for (int n = 0; n < 10; n++) {
                address = "192.0.2." + n;
                request(401, "POST", "recovery-codes", Map.of("password", "bad"));
            }
            request(429, "DELETE", "me", Map.of("password", password));
            post("login", Map.of("name", "River", "password", password));
        }

        @Test
        @DisplayName("Only a fresh launcher approval can replace the current password")
        void testFreshness() {
            register("Nick");
            directory.request("apply:" + fixtures.getFirst(), "", now);
            Assertions.assertThrows(IllegalArgumentException.class, () -> directory.request("apply:" + fixtures.get(2), "incorrect", now));
            Assertions.assertFalse(get("me").get("keyBound").getAsBoolean());
            directory.request("apply:" + fixtures.get(2), password, now);
            JsonObject start = post("login/launcher", Map.of());
            String code = start.get("code").getAsString();
            String path = "login/launcher/" + start.get("id").getAsString();
            Assertions.assertThrows(IllegalArgumentException.class, () -> directory.request("web:" + code, "", now + 120));
            Assertions.assertEquals(403, router.handle("GET", "/v1/web/" + path, "192.0.2.14",
                    "Bearer " + start.get("pollToken").getAsString(), false, "", true, "https://wrong.example").status());
            storage.sql.update("UPDATE web_sessions SET method = 'launcher', issued = ?", System.currentTimeMillis() - 301000);
            request(401, "POST", "password", Map.of("newPassword", Factors.token()));
            request(401, "POST", "recovery-codes", Map.of());
            storage.sql.update("UPDATE web_sessions SET expires = 0");
            request(401, "GET", "me", null);
        }

        @Test
        @DisplayName("Unknown and wrong password responses agree and share the account wait")
        void testThrottle() {
            register("River");
            JsonObject failure = request(401, "POST", "login", Map.of("name", "Nobody", "password", "wrong"));
            for (int i = 0; i < 10; i++) Assertions.assertEquals(failure, request(401, "POST", "login", Map.of("name", "River", "password", "wrong")));
            request(429, "POST", "login", Map.of("name", "river", "password", password));
        }
    }

    @Nested
    @DisplayName("Social data and staff")
    class PlayerTests {
        private Admin.Server server(int id, List<Long> accounts) {
            List<Admin.Member> members = new ArrayList<>();
            for (long account : accounts) members.add(new Admin.Member(600 + members.size(), account, "Untrusted", "192.0.2.91", "",
                    "1", "", DiscRegion.PAL, "NONE", "", now, now, 0, 0, true, 0, 0, 0, 0, Map.of(), "", 0, 0, 0, false));
            return new Admin.Server(id, "Lobby", "LOCAL", "192.0.2.92", 7770, "1", Admin.TELEMETRY_V1, true, members.size(), 0, now,
                    new Admin.Report(100, 1, false, members, List.of(), List.of()));
        }

        private JsonArray roster() {
            return get("servers").getAsJsonArray("items").get(0).getAsJsonObject().getAsJsonArray("roster");
        }

        @Test
        @DisplayName("A public roster requires profile and last seen permission and never identifies hidden sessions")
        void testRoster() throws Exception {
            register("Nick");
            WebDemo.clan(directory, fixtures, 0, 11, "Fireflies,FIREF", password, now);
            JsonObject initial = get("me").getAsJsonObject("privacy"); // Nick keeps the initial settings.
            Assertions.assertEquals("public", initial.get("lastSeen").getAsString());
            Assertions.assertEquals("private", initial.get("matches").getAsString());
            Operators.change(storage.sql, null, 1, Role.MODERATOR, null);
            String first = bearer;
            register("Clank");
            directory.request("apply:" + fixtures.get(10), "", now);
            directory.request("apply:" + fixtures.get(12), password, now);
            request(200, "PATCH", "me", Map.of("profile", "friends", "lastSeen", "friends"));
            post("me/friends", Map.of("name", "Nick"));
            String second = bearer;
            servers = List.of(server(1, List.of(1L, 2L, 1L, 0L, 999L)), server(2, List.of(2L)));
            router.live.poll();
            bearer = "";
            JsonObject lobby = get("servers?limit=1").getAsJsonArray("items").get(0).getAsJsonObject();
            Assertions.assertEquals(Set.of("name", "region", "official", "players", "capacity", "roster"), lobby.keySet());
            Assertions.assertEquals(5, lobby.get("players").getAsInt());
            Assertions.assertEquals(1, roster().size());
            JsonObject shown = roster().get(0).getAsJsonObject();
            Assertions.assertEquals(Set.of("account", "name", "tag", "role", "clanTag"), shown.keySet());
            Assertions.assertEquals("Nick", shown.get("name").getAsString());
            Assertions.assertEquals("moderator", shown.get("role").getAsString());
            Assertions.assertEquals("FIREF", shown.get("clanTag").getAsString());
            Assertions.assertEquals(get("players/Nick").get("tag"), shown.get("tag"));
            Assertions.assertTrue(get("servers?cursor=1").getAsJsonArray("items").get(0).getAsJsonObject().getAsJsonArray("roster").isEmpty());
            bearer = first;
            Assertions.assertEquals(1, roster().size());
            request(200, "PUT", "me/friends/2", null);
            Assertions.assertEquals(2, roster().size());
            Assertions.assertEquals("Clank", roster().get(0).getAsJsonObject().get("name").getAsString());
            bearer = second;
            request(200, "PATCH", "me", Map.of("profile", "public", "lastSeen", "private"));
            bearer = first;
            Assertions.assertEquals(1, roster().size());
            bearer = second;
            request(200, "PATCH", "me", Map.of("profile", "private", "lastSeen", "public"));
            Assertions.assertEquals(2, roster().size());
            bearer = first;
            Assertions.assertEquals(1, roster().size());
        }

        @Test
        @DisplayName("Roster filtering and sorting precede the 32 player limit")
        void testRosterLimit() {
            List<Long> members = new ArrayList<>();
            for (int n = 49; n >= 10; n--) members.add(accounts.create("Player" + n, "unused").id());
            storage.changed();
            storage.sql.update("INSERT INTO web_profiles SELECT id, 'public', 'private', 'private', true, '' FROM accounts WHERE name = 'Player10'");
            servers = List.of(server(1, members));
            router.live.poll();
            JsonArray list = roster();
            Assertions.assertEquals(32, list.size());
            for (int i = 0; i < list.size(); i++)
                Assertions.assertEquals("Player" + (11 + i), list.get(i).getAsJsonObject().get("name").getAsString());
        }

        @Test
        @DisplayName("Profiles, scoreboards, friendships and boards respect the same switches")
        void testPrivacy() {
            register("Nick");
            bind();
            String first = bearer;
            register("Clank");
            directory.request("apply:" + fixtures.get(10), "", now);
            directory.request("apply:" + fixtures.get(12), password, now);
            StatsController.memory().recordGame("LOCAL", "Test", new GameResult("rac3-60-1", "Match", 2, 44, 10, 1, List.of(
                    new GameResult.Player(1, "Nick", 0, 1, 2, 4, false), new GameResult.Player(2, "Clank", 1, 4, 2, 16, true))));
            Assertions.assertEquals(2, get("leaderboards/overall").getAsJsonArray("items").size());
            Assertions.assertTrue(get("leaderboards/deathmatch?limit=1").has("nextCursor"));
            Assertions.assertEquals(1, get("leaderboards/deathmatch?search=nick").getAsJsonArray("items").size());
            request(422, "GET", "leaderboards/overall?season=other", null);
            request(422, "PATCH", "me", Map.of("profile", "everyone"));
            request(200, "PATCH", "me", Map.of("profile", "friends", "matches", "friends", "leaderboards", false));
            post("me/friends", Map.of("name", "Nick"));
            bearer = first;
            request(404, "GET", "players/Clank", null);
            Assertions.assertEquals(1, get("me/friends").getAsJsonArray("items").size());
            request(200, "PUT", "me/friends/2", null);
            Assertions.assertEquals(1, get("players/Clank").getAsJsonArray("matches").size());
            Assertions.assertEquals(2, get("matches/1").getAsJsonArray("players").size());
            request(200, "DELETE", "me/friends/2", null);
            bearer = "";
            request(404, "GET", "players/Clank", null);
            request(404, "GET", "matches/1", null);
            Assertions.assertEquals(1, get("leaderboards/overall").getAsJsonArray("items").size());
        }

        private String deviceBan(String scope, int duration) {
            Admin.GameAction action = new Admin.GameAction(UUID.randomUUID().toString(), Admin.Operation.BAN_DEVICE,
                    1, 10, Roles.OWNER, 2, 20, Roles.PLAYER, PlayerKeys.hash("test install"), "", duration, "Conduct", List.of(), "OK");
            return AdminService.accept(storage.sql, new Admin.Submission(1, scope, action), System.currentTimeMillis());
        }

        @Test
        @DisplayName("Regional authority expires online and device sanctions disclose only their target")
        void testGameAuthority() {
            register("Moss");
            String moderator = bearer;
            register("River");
            String scope = PlayerKeys.hash("official");
            Operators.change(storage.sql, null, 1, Role.MODERATOR, null, new Operators.Policy(scope, 0));
            Assertions.assertEquals("FORBIDDEN", deviceBan(PlayerKeys.hash("another"), 60));
            Assertions.assertEquals("FORBIDDEN", deviceBan(scope, 0));
            Assertions.assertEquals("FORBIDDEN", deviceBan(scope, 604801));
            Operators.change(storage.sql, null, 2, Role.MODERATOR, null, new Operators.Policy("", 0));
            Assertions.assertEquals("FORBIDDEN", deviceBan(scope, 60));
            Admin.Policy policy = Policies.load(storage.sql);
            Assertions.assertEquals(Roles.MODERATOR, policy.forScope(scope, true).role(2));
            Assertions.assertEquals(Roles.PLAYER, policy.forScope(scope, false).role(2));
            Operators.change(storage.sql, null, 2, null, null);
            Assertions.assertEquals("OK", deviceBan(scope, 604800));
            JsonObject sanction = get("me/sanctions").getAsJsonArray("items").get(0).getAsJsonObject();
            Assertions.assertEquals("ban", sanction.get("kind").getAsString());
            Assertions.assertFalse(sanction.toString().contains(PlayerKeys.hash("test install")));
            bearer = moderator;
            Assertions.assertTrue(get("me/sanctions").getAsJsonArray("items").isEmpty());
            request(404, "POST", "me/appeals", Map.of("sanction", sanction.get("id").getAsString(), "message", "Review"));
            JsonObject challenge = post("/auth/login", Map.of("username", "Moss", "password", password));
            bearer = "Bearer " + post("/auth/totp/setup", Map.of("challenge", challenge.get("challenge").getAsString(),
                    "code", Factors.code(ApiTests.seed(challenge), System.currentTimeMillis() / 30000))).get("token").getAsString();
            get("/reports");
            request(403, "PUT", "/admins", Map.of("account", 2, "role", "viewer"));
            request(403, "POST", "/bans", Map.of("target", "account", "value", "2", "duration", 604801, "reason", "Conduct"));
            storage.sql.update("UPDATE staff_policy SET expires = ? WHERE account_id = 1", System.currentTimeMillis() - 1);
            request(401, "GET", "/auth/me", null);
            Assertions.assertEquals(Roles.PLAYER, Policies.load(storage.sql).forScope(scope, true).role(1));
            Assertions.assertEquals("FORBIDDEN", deviceBan(scope, 60));
        }

        @Test
        @DisplayName("A website login can enroll staff but cannot skip TOTP or appeal another player's mute")
        void testStaff() {
            register("OwnerOne");
            Operators.change(storage.sql, null, 1, Role.OWNER, null);
            request(401, "GET", "/auth/me", null);
            JsonObject challenge = post("/auth/web", Map.of());
            String admin = "Bearer " + post("/auth/totp/setup", Map.of("challenge", challenge.get("challenge").getAsString(),
                    "code", Factors.code(ApiTests.seed(challenge), System.currentTimeMillis() / 30000))).get("token").getAsString();
            register("Nick");
            String second = bearer;
            register("Visitor");
            String visitor = bearer;
            bearer = admin;
            String scope = PlayerKeys.hash("game");
            String mute = post("/players/3/mute", Map.of("duration", 600)).get("id").getAsString();
            request(200, "PUT", "/admins", Map.of("account", 2, "role", "moderator", "scopes", List.of(scope),
                    "expiresAt", Dashboard.iso(System.currentTimeMillis() + 60000)));
            Admin.Policy policy = Policies.load(storage.sql);
            Assertions.assertEquals(Roles.MODERATOR, policy.forScope(scope).role(2));
            Assertions.assertEquals(Roles.PLAYER, policy.forScope(PlayerKeys.hash("elsewhere")).role(2));
            Assertions.assertEquals(1, get("/admins/2/history").getAsJsonArray("items").size());
            request(422, "PUT", "/admins", Map.of("account", 2, "role", "admin", "scopes", List.of("x")));
            request(422, "PUT", "/admins", Map.of("account", 2, "role", "admin", "scopes", List.of(scope, scope)));
            request(403, "DELETE", "/admins", Map.of("account", 1));
            request(422, "PUT", "/admins", Map.of("account", 2, "role", "admin", "expiresAt", Dashboard.iso(1)));
            bearer = second;
            request(404, "POST", "me/appeals", Map.of("sanction", mute, "message", "No"));
            bearer = visitor;
            Map<String, String> appeal = Map.of("sanction", mute, "message", "Check the replay");
            String ticket = post("me/appeals", appeal).get("id").getAsString();
            request(409, "POST", "me/appeals", appeal);
            bearer = admin;
            post("/appeals", Map.of("id", ticket, "accept", true, "reason", "Reviewed"));
            request(200, "DELETE", "/admins", Map.of("account", 2));
            Assertions.assertEquals(Roles.PLAYER, Policies.load(storage.sql).forScope(scope).role(2));
            bearer = visitor;
            Assertions.assertTrue(get("me").getAsJsonArray("sanctions").isEmpty());
        }
    }

    /** Only the transport is replaced in these tests. */

    private final class Link implements HubLink {
        /** @return The registrations selected by this test. */

        @Override
        public Admin.Snapshot snapshot(long after) {
            return new Admin.Snapshot("test", servers, List.of(), List.of());
        }

        /** @return Policy acknowledgement. */

        @Override
        public String execute(Admin.Command command) {
            return "OK";
        }

        /** @return The authenticated service secret. */

        @Override
        public String networkKey() {
            return directory.networkKey();
        }

        /** @return The real primary's response. */

        @Override
        public Admin.WebReply web(Admin.WebRequest request) {
            if (request.operation() == Admin.WebOp.START) {
                Assertions.assertFalse(request.value().contains(address));
                Assertions.assertTrue(request.value().matches("[A-Z2-7]{8}:[0-9a-f]{64}:" + ORIGIN));
            }
            return directory.web(request, now);
        }

        /** No transport to close. */

        @Override
        public void close() {}
    }
}
