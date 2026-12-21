package com.openrac.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.moderation.banlist.BanList;
import com.openrac.hub.moderation.banlist.ListFetcher;
import com.openrac.hub.moderation.banlist.SubscriptionStore;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.model.Admin;

import java.security.KeyPairGenerator;
import java.time.Clock;
import java.util.List;
import java.util.Map;

/** Exercises the real router, role checks, committed policy refresh and append-only audit path. */

@DisplayName("Ban list administration")
class BanListApiTests {
    private static final String ROOT = "c".repeat(64);
    private static final String ISSUER = "league";
    private static final String PATH = "/v1/ban-lists";
    private static final String LIST = PATH + "/" + ISSUER;
    private final String token = Factors.token();
    private final Link hub = new Link();
    private Storage storage;
    private ServerKey signer;
    private Router router;
    private BanListPoller poller;

    @BeforeEach
    void prepare() throws Exception {
        signer = new ServerKey.Jdk(KeyPairGenerator.getInstance("Ed25519").generateKeyPair());
        MemoryAccountStore accounts = new MemoryAccountStore();
        accounts.create("Operator", "unused");
        AccountController.setStore(accounts);
        storage = new Storage("", "", "");
        Operators.change(storage.sql, null, 1, Role.OWNER, null);
        long now = System.currentTimeMillis();
        storage.sql.update("INSERT INTO admin_sessions VALUES (?, 1, ?, ?)", PlayerKeys.hash(token), now, now);
        router = new Router(storage, signer, hub, Clock.systemUTC());
        poller = new BanListPoller(storage, router.live);
    }

    @AfterEach
    void close() {
        poller.close();
        storage.close();
        AccountController.setStore(new MemoryAccountStore());
    }

    private JsonObject request(int expected, String method, String uri, Object body) {
        Router.Response response = router.handle(method, uri, "127.0.0.1", "Bearer " + token, true, body == null ? "" : Router.json.toJson(body));
        Assertions.assertEquals(expected, response.status(), method + " " + uri + " " + response.body());
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private JsonObject get(String path) {
        return request(200, "GET", path, null);
    }

    private Map<String, String> add() {
        return Map.of("issuer", ISSUER, "url", "https://lists.example/league", "publicKey", signer.publicKey(), "reason", "Test");
    }

    private void refresh() {
        long now = System.currentTimeMillis() / 1000;
        BanList.Entry ban = new BanList.Entry(ROOT, BanList.Action.BAN, "Test", now, 1200, "Contact us", false);
        BanList.Entry mute = new BanList.Entry(ROOT, BanList.Action.MUTE_CHAT, "Test", now, 600, "Appeal", true);
        String document = new BanList(ISSUER, 4, now, now + 3600, List.of(ban, mute)).sign(signer);
        poller.finish(new SubscriptionStore(storage.sql).find(ISSUER), new ListFetcher.Response(200, null, document));
        router.live.poll();
    }

    @Nested
    @DisplayName("Operator workflow")
    class OperatorTests {
        @Test
        @DisplayName("Add, fetch, preview, local exceptions and removal update policy and audit")
        void testChanges() {
            request(200, "POST", PATH, add());
            JsonObject pending = get(PATH).getAsJsonArray("items").get(0).getAsJsonObject();
            Assertions.assertTrue(pending.get("stale").getAsBoolean());
            Assertions.assertFalse(pending.has("lastFetch"));
            Assertions.assertEquals("PENDING", pending.get("status").getAsString());
            refresh();
            String revision = storage.sql.queryOne("SELECT reason FROM admin_audit WHERE action = 'BAN_LIST_FETCH'", row -> row.getString(1));
            Assertions.assertTrue(revision.matches("serial=4 sha256=[0-9a-f]{64}"));
            JsonObject status = get(LIST + "/status");
            Assertions.assertTrue(status.has("lastFetch"));
            Assertions.assertTrue(status.has("lastSuccess"));
            Assertions.assertEquals(4, status.get("serial").getAsLong());
            Assertions.assertFalse(status.get("stale").getAsBoolean());
            JsonObject preview = get(LIST + "/preview?limit=1");
            Assertions.assertEquals("1", preview.get("nextCursor").getAsString());
            JsonObject ban = preview.getAsJsonArray("items").get(0).getAsJsonObject();
            Assertions.assertTrue(ban.get("active").getAsBoolean());
            Assertions.assertEquals("Contact us", ban.get("appeal").getAsString());
            Assertions.assertTrue(get(LIST + "/preview?cursor=1").getAsJsonArray("items").get(0).getAsJsonObject().get("revoked").getAsBoolean());
            Assertions.assertTrue(hub.policy.limits(0, ROOT, null).banned());

            Map<String, String> exception = Map.of("account", ROOT, "reason", "Appeal accepted");
            request(200, "POST", LIST + "/exceptions", exception);
            Assertions.assertFalse(hub.policy.limits(0, ROOT, null).banned());
            Assertions.assertEquals(ROOT, get(LIST + "/exceptions").getAsJsonArray("items").get(0).getAsString());
            Assertions.assertTrue(get(LIST + "/preview").getAsJsonArray("items").get(0).getAsJsonObject().get("exempt").getAsBoolean());
            request(200, "DELETE", LIST + "/exceptions", exception);
            Assertions.assertTrue(hub.policy.limits(0, ROOT, null).banned());
            request(200, "DELETE", LIST, Map.of("reason", "Retired"));
            Assertions.assertFalse(hub.policy.limits(0, ROOT, null).banned());
            Assertions.assertTrue(get(PATH).getAsJsonArray("items").isEmpty());
            request(404, "GET", LIST + "/status", null);
            Assertions.assertEquals(List.of("BAN_LIST_ADD", "BAN_LIST_FETCH", "BAN_LIST_EXEMPT", "BAN_LIST_RESTORE", "BAN_LIST_REMOVE"),
                    storage.sql.queryAll("SELECT action FROM admin_audit WHERE target = ? ORDER BY id", row -> row.getString(1), ISSUER));
        }

        @Test
        @DisplayName("Revoke immediately disables a signer, rotation starts a new conditional fetch cycle")
        void testKeys() throws Exception {
            request(200, "POST", PATH, add());
            refresh();
            String endpoint = "/v1/ban-list-revocations";
            Map<String, String> retired = Map.of("publicKey", signer.publicKey(), "reason", "Compromised");
            request(200, "POST", endpoint, retired);
            Assertions.assertFalse(hub.policy.limits(0, ROOT, null).banned());
            Assertions.assertEquals("REVOKED", get(LIST + "/status").get("status").getAsString());
            request(409, "POST", endpoint, retired);
            String next = new ServerKey.Jdk(KeyPairGenerator.getInstance("Ed25519").generateKeyPair()).publicKey();
            request(200, "PATCH", LIST, Map.of("publicKey", next, "reason", "New key"));
            Assertions.assertEquals("PENDING", get(LIST + "/status").get("status").getAsString());
            Assertions.assertEquals(next, get(LIST + "/status").get("publicKey").getAsString());
            request(409, "PATCH", LIST, retired);
        }

        @Test
        @DisplayName("Mutation header, owner permission, field validation and denied writes are enforced")
        void testRole() {
            Assertions.assertEquals(403, router.handle("POST", PATH, "127.0.0.1", "Bearer " + token, false, "{}").status());
            Assertions.assertEquals(401, router.handle("GET", PATH, "127.0.0.1", "", false, "").status());
            request(422, "POST", PATH, Map.of("issuer", ISSUER, "url", "https://user@host/feed", "publicKey", signer.publicKey(), "reason", "Test"));
            request(200, "POST", PATH, add());
            request(409, "POST", PATH, add());
            request(422, "POST", LIST + "/exceptions", Map.of("ip", "192.0.2.1", "reason", "Test"));
            storage.sql.update("UPDATE admin_roles SET role_name = 'ADMIN'");
            request(403, "DELETE", LIST, Map.of("reason", "Forbidden"));
            Assertions.assertFalse(get(LIST + "/status").has("url"));
            Assertions.assertEquals("FORBIDDEN", storage.sql.queryOne("SELECT result FROM admin_audit WHERE action = 'BAN_LIST_REMOVE'", row -> row.getString(1)));
        }
    }

    /** Records the committed full policy sent to the authenticated hub. */

    private static final class Link implements HubLink {
        private Admin.Policy policy = Admin.Policy.open;

        /** @return The current hub boot with no live clients. */

        @Override
        public Admin.Snapshot snapshot(long after) {
            return new Admin.Snapshot("test", List.of(), List.of(), List.of());
        }

        /** @return A successful policy receipt. */

        @Override
        public String execute(Admin.Command command) {
            policy = command.policy();
            return "OK";
        }

        /** The in-process link owns no sockets. */

        @Override
        public void close() {}
    }
}
