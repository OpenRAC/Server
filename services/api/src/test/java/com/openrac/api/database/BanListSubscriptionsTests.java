package com.openrac.api.database;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.database.Database;
import com.openrac.common.database.Sql;
import com.openrac.common.database.banlists.SubscriptionRow;
import com.openrac.common.database.moderation.BanDao;
import com.openrac.common.database.moderation.BanRow;
import com.openrac.common.moderation.BanList;
import com.openrac.common.moderation.BanListFetcher;
import com.openrac.common.moderation.BanListPolicy;
import com.openrac.common.moderation.BanListSubscriptions;
import com.openrac.common.moderation.Policies;
import com.openrac.common.net.packets.model.policy.SanctionLimits;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Signed ban lists of other communities, down to the policy the servers receive.
 */

@DisplayName("Signed account moderation")
class BanListSubscriptionsTests {
    private static final String ROOT = "a".repeat(64);
    private static final String URL = "https://lists.example/test";
    private final long now = System.currentTimeMillis() / 1000;
    private Storage storage;
    private BanListSubscriptions store;
    private ServerKey first;
    private ServerKey second;

    @BeforeEach
    void prepare() throws Exception {
        first = TestKeys.create();
        second = TestKeys.create();
        storage = new Storage("", "", "");
        store = new BanListSubscriptions(storage.getSql());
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
        return store.finish(store.find(issuer), new BanListFetcher.Response(200, "\"v1\"", document), now * 1000);
    }

    private SanctionLimits limits() {
        return Policies.load(storage.getSql()).limits(0, ROOT, null);
    }

    @Nested
    @DisplayName("Projection and release")
    class PolicyTests {
        @Test
        @DisplayName("Overlapping issuers, scope, numeric alias, signed revocation, exception and release")
        void testOverlappingBans() {
            storage.getSql().update("INSERT INTO accounts(id, player_key) VALUES (23, ?)", ROOT);
            Assertions.assertTrue(store.add("two", URL, second.publicKey()));
            BanList.Entry shorter = entry(BanList.Action.BAN, 300, false);
            BanList.Entry longer = entry(BanList.Action.BAN, 800, false);
            BanList.Entry voice = entry(BanList.Action.MUTE_VOICE, 8000, false);
            Assertions.assertEquals("UPDATED", receive("one", signed("one", 1, first, shorter, voice)));
            Assertions.assertEquals("UPDATED", receive("two", signed("two", 2, second, longer)));
            Assertions.assertEquals((now + 799) * 1000, limits().ban());
            Assertions.assertEquals((now + 3600) * 1000, limits().voice());
            Assertions.assertEquals(0, limits().chat());
            Assertions.assertEquals(limits(), Policies.load(storage.getSql()).limits(23, "", null));
            Assertions.assertFalse(Policies.load(storage.getSql()).limits(0, "", null).banned());

            Assertions.assertTrue(store.setException("two", ROOT, true));
            Assertions.assertEquals((now + 299) * 1000, limits().ban());
            Assertions.assertTrue(store.setException("two", ROOT, false));
            Assertions.assertEquals((now + 799) * 1000, limits().ban());
            receive("two", signed("two", 3, second, entry(BanList.Action.BAN, 800, true)));
            Assertions.assertEquals((now + 299) * 1000, limits().ban());
            receive("one", signed("one", 2, first));
            Assertions.assertEquals(SanctionLimits.none, limits());
        }

        @Test
        @DisplayName("Removing a feed prevents late response resurrection and preserves local bans and the serial floor")
        void testRemoval() {
            String doc = signed("one", 7, first, entry(BanList.Action.BAN, 200, false));
            receive("one", doc);
            SubscriptionRow before = store.find("one");
            Assertions.assertTrue(limits().banned());
            store.remove("one");
            Assertions.assertFalse(limits().banned());
            Assertions.assertTrue(store.findAll().isEmpty());
            store.add("one", URL, first.publicKey());
            Assertions.assertNull(store.finish(before, new BanListFetcher.Response(200, null, doc), now * 1000));
            Assertions.assertEquals("ROLLBACK", receive("one", doc));
            new BanDao(storage.getSql()).insert(new BanRow("local", "PLAYER_KEY", ROOT, "Test", 1, 1, Long.MAX_VALUE, null, ""));
            store.setException("one", ROOT, true);
            store.remove("one");
            Assertions.assertEquals(Long.MAX_VALUE, limits().ban());
        }

        @Test
        @DisplayName("Rotation preserves monotonicity and revoking a pin disables every issuer using it")
        void testRotation() {
            BanList.Entry ban = entry(BanList.Action.BAN, 100, false);
            receive("one", signed("one", 4, first, ban));
            SubscriptionRow before = store.find("one");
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
            Assertions.assertTrue(store.findDue(Long.MAX_VALUE).isEmpty());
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
            Assertions.assertEquals("INVALID_304", store.finish(store.find("one"), new BanListFetcher.Response(304, null, ""), start));
            receive("one", doc);
            SubscriptionRow accepted = store.find("one");
            Assertions.assertTrue(store.findDue(start + 599_999).isEmpty());
            Assertions.assertEquals(List.of("one"), store.findDue(start + 600_000));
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
            SubscriptionRow local = new SubscriptionRow("one", loopback, first.publicKey(), 1, 1, doc, accepted.etag(), start, start, "UPDATED");
            try (BanListFetcher client = new BanListFetcher()) {
                try {
                    Assertions.assertEquals("UNCHANGED", store.finish(accepted, client.fetch(local), start + 600_000));
                    Assertions.assertEquals("\"v1\"", header.get());
                } finally {
                    origin.stop(0);
                }
                SubscriptionRow fresh = store.find("one");
                Assertions.assertEquals(start + 1_800_000, BanListSubscriptions.getFreshDeadline(fresh, BanListSubscriptions.readCached(fresh)));
                Assertions.assertEquals("UNREACHABLE", store.finish(fresh, client.fetch(local), start + 1_200_000));
                SubscriptionRow stale = store.find("one");
                Assertions.assertEquals(0, BanListSubscriptions.getFreshDeadline(stale, BanListSubscriptions.readCached(stale)));
                Assertions.assertTrue(limits().banned());
                Assertions.assertEquals("EXPIRED", store.finish(stale, new BanListFetcher.Response(304, null, ""), start + 3_600_000));
                Assertions.assertEquals(doc, store.find("one").document());
                BanListPolicy policy = BanListPolicy.load(storage.getSql(), start + 3_600_000);
                Assertions.assertEquals("", policy.candidates());
                Assertions.assertTrue(policy.rules().isEmpty());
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
                BanListSubscriptions persistent = new BanListSubscriptions(new Sql(db.getPool()));
                Assertions.assertTrue(persistent.add(issuer, URL, first.publicKey()));
                persistent.finish(persistent.find(issuer), new BanListFetcher.Response(200, "\"cached\"", doc), now * 1000);
                persistent.finish(persistent.find(issuer), new BanListFetcher.Response(0, null, ""), now * 1000);
            }
            try (Storage restarted = new Storage(url, user, pass)) {
                BanListSubscriptions persistent = new BanListSubscriptions(restarted.getSql());
                SubscriptionRow retained = persistent.find(issuer);
                Assertions.assertEquals("UNREACHABLE", retained.outcome());
                Assertions.assertEquals("\"cached\"", retained.etag());
                Assertions.assertTrue(Policies.load(restarted.getSql()).limits(0, ROOT, null).banned());
                String old = signed(issuer, 1, first);
                Assertions.assertEquals("ROLLBACK", persistent.finish(retained, new BanListFetcher.Response(200, null, old), now * 1000));
                persistent.remove(issuer);
            }
        }
    }
}
