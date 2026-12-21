package com.openrac.api;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.hub.admin.Policies;
import com.openrac.hub.database.Database;
import com.openrac.hub.database.Sql;
import com.openrac.hub.moderation.banlist.BanList;
import com.openrac.hub.moderation.banlist.ListFetcher;
import com.openrac.hub.moderation.banlist.ListPolicy;
import com.openrac.hub.moderation.banlist.SubscriptionStore;
import com.openrac.hub.moderation.banlist.SubscriptionStore.Subscription;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.model.Admin;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises signed subscriptions at the same policy boundary as local moderation. */

@DisplayName("Signed account moderation")
class BanListTests {
    private static final String ROOT = "a".repeat(64);
    private static final String URL = "https://lists.example/test";
    private final long now = System.currentTimeMillis() / 1000;
    private Storage storage;
    private SubscriptionStore store;
    private ServerKey first;
    private ServerKey second;

    @BeforeEach
    void prepare() throws Exception {
        first = new ServerKey.Jdk(KeyPairGenerator.getInstance("Ed25519").generateKeyPair());
        second = new ServerKey.Jdk(KeyPairGenerator.getInstance("Ed25519").generateKeyPair());
        storage = new Storage("", "", "");
        store = new SubscriptionStore(storage.sql);
        Assertions.assertTrue(store.add("one", URL, first.publicKey()));
    }

    @AfterEach
    void close() {
        storage.close();
    }

    private BanList.Entry entry(BanList.Action action, long seconds, boolean revoked) {
        return new BanList.Entry(ROOT, action, "Test", now - 1, seconds, "Contact the operator", revoked);
    }

    private String signed(String issuer, long serial, ServerKey key, BanList.Entry... entries) {
        return new BanList(issuer, serial, now - 1, now + 3600, List.of(entries)).sign(key);
    }

    private String receive(String issuer, String document) {
        return store.finish(store.find(issuer), new ListFetcher.Response(200, "\"v1\"", document), now * 1000);
    }

    private Admin.Limits limits() {
        return Policies.load(storage.sql).limits(0, ROOT, null);
    }

    @Nested
    @DisplayName("Projection and release")
    class PolicyTests {
        @Test
        @DisplayName("Overlapping issuers, scope, numeric alias, signed revocation, exception and release")
        void testOverlappingBans() {
            storage.sql.update("INSERT INTO accounts(id, player_key) VALUES (23, ?)", ROOT);
            Assertions.assertTrue(store.add("two", URL, second.publicKey()));
            BanList.Entry shorter = entry(BanList.Action.BAN, 300, false);
            BanList.Entry longer = entry(BanList.Action.BAN, 800, false);
            BanList.Entry voice = entry(BanList.Action.MUTE_VOICE, 8000, false);
            Assertions.assertEquals("UPDATED", receive("one", signed("one", 1, first, shorter, voice)));
            Assertions.assertEquals("UPDATED", receive("two", signed("two", 2, second, longer)));
            Assertions.assertEquals((now + 799) * 1000, limits().ban());
            Assertions.assertEquals((now + 3600) * 1000, limits().voice());
            Assertions.assertEquals(0, limits().chat());
            Assertions.assertEquals(limits(), Policies.load(storage.sql).limits(23, "", null));
            Assertions.assertFalse(Policies.load(storage.sql).limits(0, "", null).banned());

            Assertions.assertTrue(store.exception("two", ROOT, true));
            Assertions.assertEquals((now + 299) * 1000, limits().ban());
            Assertions.assertTrue(store.exception("two", ROOT, false));
            Assertions.assertEquals((now + 799) * 1000, limits().ban());
            receive("two", signed("two", 3, second, entry(BanList.Action.BAN, 800, true)));
            Assertions.assertEquals((now + 299) * 1000, limits().ban());
            receive("one", signed("one", 2, first));
            Assertions.assertEquals(Admin.Limits.none, limits());
        }

        @Test
        @DisplayName("Removing a feed prevents late response resurrection and preserves local bans and the serial floor")
        void testRemoval() {
            String doc = signed("one", 7, first, entry(BanList.Action.BAN, 200, false));
            receive("one", doc);
            Subscription before = store.find("one");
            Assertions.assertTrue(limits().banned());
            store.remove("one");
            Assertions.assertFalse(limits().banned());
            Assertions.assertTrue(store.all().isEmpty());
            store.add("one", URL, first.publicKey());
            Assertions.assertNull(store.finish(before, new ListFetcher.Response(200, null, doc), now * 1000));
            Assertions.assertEquals("ROLLBACK", receive("one", doc));
            storage.sql.update("INSERT INTO bans VALUES ('local', 'PLAYER_KEY', ?, 'Test', 1, 1, ?, NULL)", ROOT, Long.MAX_VALUE);
            store.exception("one", ROOT, true);
            store.remove("one");
            Assertions.assertEquals(Long.MAX_VALUE, limits().ban());
        }

        @Test
        @DisplayName("Rotation preserves monotonicity and revoking a pin disables every issuer using it")
        void testRotation() {
            BanList.Entry ban = entry(BanList.Action.BAN, 100, false);
            receive("one", signed("one", 4, first, ban));
            Subscription before = store.find("one");
            Assertions.assertTrue(store.rotate(before, second.publicKey()));
            Assertions.assertFalse(limits().banned());
            Assertions.assertNull(store.find("one").etag());
            Assertions.assertEquals("BAD_SIGNATURE", receive("one", signed("one", 5, first, ban)));
            Assertions.assertEquals("ROLLBACK", receive("one", signed("one", 3, second, ban)));
            Assertions.assertEquals("UPDATED", receive("one", signed("one", 5, second, ban)));
            store.add("two", URL, second.publicKey());
            receive("two", signed("two", 1, second, ban));
            Assertions.assertTrue(limits().banned());
            Assertions.assertTrue(store.revoke(second.publicKey(), now * 1000));
            Assertions.assertFalse(limits().banned());
            Assertions.assertEquals("REVOKED", store.find("two").outcome());
            Assertions.assertTrue(store.due(Long.MAX_VALUE).isEmpty());
            Assertions.assertFalse(store.add("three", URL, second.publicKey()));
            Assertions.assertTrue(store.rotate(store.find("one"), first.publicKey()));
            Assertions.assertFalse(store.rotate(store.find("one"), second.publicKey()));
        }
    }

    @Nested
    @DisplayName("Canonical signed snapshots")
    class ValidationTests {
        @Test
        @DisplayName("The documented publisher encoding verifies independently of the reference encoder")
        void testFormat() {
            String body = """
                    {"issuer":"one","serial":1,"issuedAt":%d,"expiresAt":%d,"entries":[{"account":"%s","action":"MUTE_CHAT",\
                    "reason":"Test","startsAt":%d,"duration":300,"appeal":"Contact the operator","revoked":false}]}\
                    """.formatted(now - 1, now + 3600, ROOT, now - 1);
            String signature = first.sign(("openrac-ban-list-v1:" + body).getBytes(StandardCharsets.UTF_8));
            String document = "{\"list\":" + body + ",\"signature\":\"" + signature + "\"}";
            Assertions.assertEquals("UPDATED", receive("one", document));
            Assertions.assertEquals(document, signed("one", 1, first, entry(BanList.Action.MUTE_CHAT, 300, false)));
            Assertions.assertEquals((now + 299) * 1000, limits().chat());
            Assertions.assertFalse(limits().banned());
        }

        @Test
        @DisplayName("Reject altered bytes, duplicate properties, non-account scopes, wrong issuers and invalid deadlines")
        void testRejections() {
            BanList.Entry ban = entry(BanList.Action.BAN, 120, false);
            String good = signed("one", 6, first, ban);
            Assertions.assertEquals("UPDATED", receive("one", good));
            Assertions.assertEquals("BAD_SIGNATURE", receive("one", good.replace("Test", "Other")));
            Assertions.assertEquals("WRONG_ISSUER", receive("one", signed("two", 7, first)));
            Assertions.assertEquals("ROLLBACK", receive("one", signed("one", 5, first)));
            Assertions.assertEquals("ROLLBACK", receive("one", signed("one", 6, first)));
            Assertions.assertEquals("EXPIRED", receive("one", new BanList("one", 7, now - 10, now, List.of()).sign(first)));
            Assertions.assertEquals("FUTURE", receive("one", new BanList("one", 8, now + 10, now + 30, List.of()).sign(first)));
            for (String invalid : List.of(" ", good + " ", good.replace("\"serial\":6", "\"serial\":5,\"serial\":6"),
                    good.replace("account", "device"), good.replace("account", "ip"), good.replace("BAN", "BAN_IP")))
                Assertions.assertEquals("INVALID_DOCUMENT", receive("one", invalid));

            Assertions.assertThrows(IllegalArgumentException.class, () -> signed("one", 9, first, ban, ban));
            Assertions.assertThrows(IllegalArgumentException.class, () -> store.add("two", "http://example.org", first.publicKey()));
            Assertions.assertEquals(good, store.find("one").document());
            Assertions.assertEquals("\"v1\"", store.find("one").etag());
            Assertions.assertTrue(limits().banned());
        }

        @Test
        @DisplayName("Ten minute cadence, conditional HTTP requests, unreachable origins and signed expiry")
        void testFetch() throws Exception {
            long start = now * 1000;
            String doc = signed("one", 1, first, entry(BanList.Action.BAN, 8000, false));
            Assertions.assertEquals("INVALID_304", store.finish(store.find("one"), new ListFetcher.Response(304, null, ""), start));
            receive("one", doc);
            Subscription accepted = store.find("one");
            Assertions.assertTrue(store.due(start + 599_999).isEmpty());
            Assertions.assertEquals(List.of("one"), store.due(start + 600_000));
            AtomicReference<String> header = new AtomicReference<>();
            HttpServer origin = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            origin.createContext("/", exchange -> {
                header.set(exchange.getRequestHeaders().getFirst("If-None-Match"));
                exchange.sendResponseHeaders(304, -1);
                exchange.close();
            });
            origin.start();
            // Only the transport fixture uses HTTP. Subscriptions require HTTPS.
            String loopback = "http://127.0.0.1:" + origin.getAddress().getPort();
            Subscription local = new Subscription("one", loopback, first.publicKey(), 1, 1, doc, accepted.etag(), start, start, "UPDATED");
            try (ListFetcher client = new ListFetcher()) {
                try {
                    Assertions.assertEquals("UNCHANGED", store.finish(accepted, client.fetch(local), start + 600_000));
                    Assertions.assertEquals("\"v1\"", header.get());
                } finally {
                    origin.stop(0);
                }
                Subscription fresh = store.find("one");
                Assertions.assertEquals(start + 1_800_000, fresh.freshUntil(fresh.cached()));
                Assertions.assertEquals("UNREACHABLE", store.finish(fresh, client.fetch(local), start + 1_200_000));
                Subscription stale = store.find("one");
                Assertions.assertEquals(0, stale.freshUntil(stale.cached()));
                Assertions.assertTrue(limits().banned());
                Assertions.assertEquals("EXPIRED", store.finish(stale, new ListFetcher.Response(304, null, ""), start + 3_600_000));
                Assertions.assertEquals(doc, store.find("one").document());
                List<Admin.Rule> rules = new ArrayList<>();
                Assertions.assertEquals("", ListPolicy.append(storage.sql, start + 3_600_000, rules));
                Assertions.assertTrue(rules.isEmpty());
            }
        }
    }

    @Nested
    @DisplayName("Durable subscriptions")
    class PersistenceTests {
        @Test
        @DisplayName("A fresh PostgreSQL pool enforces the last copy and rejects rollback after an outage")
        void testRestart() {
            String url = System.getenv("TEST_DATABASE_URL");
            Assumptions.assumeTrue(url != null && !url.isBlank());
            String user = System.getenv().getOrDefault("TEST_DATABASE_USER", "openrac");
            String pass = System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", "");
            String issuer = "test-" + UUID.randomUUID();
            String doc = signed(issuer, 9, first, entry(BanList.Action.BAN, 1000, false));
            try (Database db = new Database(url, user, pass, 2)) {
                SubscriptionStore persistent = new SubscriptionStore(new Sql(db.getPool()));
                Assertions.assertTrue(persistent.add(issuer, URL, first.publicKey()));
                persistent.finish(persistent.find(issuer), new ListFetcher.Response(200, "\"cached\"", doc), now * 1000);
                persistent.finish(persistent.find(issuer), new ListFetcher.Response(0, null, ""), now * 1000);
            }
            try (Storage restarted = new Storage(url, user, pass)) {
                SubscriptionStore persistent = new SubscriptionStore(restarted.sql);
                Subscription retained = persistent.find(issuer);
                Assertions.assertEquals("UNREACHABLE", retained.outcome());
                Assertions.assertEquals("\"cached\"", retained.etag());
                Assertions.assertTrue(Policies.load(restarted.sql).limits(0, ROOT, null).banned());
                String old = signed(issuer, 1, first);
                Assertions.assertEquals("ROLLBACK", persistent.finish(retained, new ListFetcher.Response(200, null, old), now * 1000));
                persistent.remove(issuer);
            }
        }
    }
}
