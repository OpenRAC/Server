package com.openrac.api.controllers;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.api.SilentHub;
import com.openrac.api.StaffGrants;
import com.openrac.api.TestApi;
import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.Role;
import com.openrac.api.net.http.ApiResponse;
import com.openrac.api.utils.JsonUtils;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.api.worker.BanListWorker;
import com.openrac.common.database.staff.StaffSessionDao;
import com.openrac.common.moderation.BanList;
import com.openrac.common.moderation.BanListFetcher;
import com.openrac.common.moderation.BanListSubscriptions;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.controllers.AccountController;
import com.openrac.hub.database.MemoryHubStorage;

import java.time.Clock;
import java.util.List;
import java.util.Map;

/**
 * Subscribing to the ban lists of other communities, from the request to the policy servers receive.
 */

@DisplayName("Ban list administration")
class BanListControllerTests {
    private static final String ROOT = "c".repeat(64);
    private static final String ISSUER = "league";
    private static final String PATH = "/v1/ban-lists";
    private static final String LIST = PATH + "/" + ISSUER;
    private final String token = Secrets.createToken();
    private final SilentHub hub = new SilentHub();
    private Storage storage;
    private ServerKey signer;
    private TestApi api;
    private BanListWorker poller;

    @BeforeEach
    void prepare() throws Exception {
        signer = TestKeys.create();
        MemoryHubStorage accounts = new MemoryHubStorage();
        accounts.getAccounts().insert("Operator", "unused");
        AccountController.setStorage(accounts);
        storage = new Storage("", "", "");
        StaffGrants.grant(storage, 1, Role.OWNER);
        long now = System.currentTimeMillis();
        new StaffSessionDao(storage.getSql()).insert(PlayerKeys.hash(token), 1, false, now);
        api = new TestApi(storage, signer, hub, Clock.systemUTC());
        poller = new BanListWorker(storage, api.getServices().getNetworkServices().getPolicy());
    }

    @AfterEach
    void close() {
        poller.close();
        storage.close();
        AccountController.setStorage(new MemoryHubStorage());
    }

    /**
     * @param expected The expected status.
     * @param method The verb.
     * @param uri The whole path.
     * @param body The JSON body, or null for none.
     * @return The parsed answer.
     */

    private JsonObject request(int expected, String method, String uri, Object body) {
        ApiResponse response = api.handle(method, uri, "127.0.0.1", "Bearer " + token, true, body == null ? "" : JsonUtils.toJson(body));
        Assertions.assertEquals(expected, response.status(), method + " " + uri + " " + response.body());
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    /**
     * @param path The whole path.
     * @return The answer, which must be a success.
     */

    private JsonObject get(String path) {
        return request(200, "GET", path, null);
    }

    /**
     * @return The request that subscribes to the test's list.
     */

    private Map<String, String> add() {
        return Map.of("issuer", ISSUER, "url", "https://lists.example/league", "publicKey", signer.publicKey(), "reason", "Test");
    }

    /**
     * Fetches the list, which bans and once muted the same account, and sends the new policy.
     */

    private void refresh() {
        long now = System.currentTimeMillis() / 1000;
        BanList.Entry ban = new BanList.Entry(ROOT, BanList.Action.BAN, "Test", now, 1200, "Contact us", false);
        BanList.Entry mute = new BanList.Entry(ROOT, BanList.Action.MUTE_CHAT, "Test", now, 600, "Appeal", true);
        String document = new BanList(ISSUER, 4, now, now + 3600, List.of(ban, mute)).sign(signer);
        poller.finish(new BanListSubscriptions(storage.getSql()).find(ISSUER), new BanListFetcher.Response(200, null, document));
        api.poll();
    }

    /**
     * @return Whether the policy servers last received bans the listed account.
     */

    private boolean isBanned() {
        return hub.getLastCommand().policy().limits(0, ROOT, null).banned();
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
            String revision = storage.getSql().queryOne("SELECT reason FROM admin_audit WHERE action = 'BAN_LIST_FETCH'", row -> row.getString(1));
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
            Assertions.assertTrue(isBanned());

            Map<String, String> exception = Map.of("account", ROOT, "reason", "Appeal accepted");
            request(200, "POST", LIST + "/exceptions", exception);
            Assertions.assertFalse(isBanned());
            Assertions.assertEquals(ROOT, get(LIST + "/exceptions").getAsJsonArray("items").get(0).getAsString());
            Assertions.assertTrue(get(LIST + "/preview").getAsJsonArray("items").get(0).getAsJsonObject().get("exempt").getAsBoolean());
            request(200, "DELETE", LIST + "/exceptions", exception);
            Assertions.assertTrue(isBanned());
            request(200, "DELETE", LIST, Map.of("reason", "Retired"));
            Assertions.assertFalse(isBanned());
            Assertions.assertTrue(get(PATH).getAsJsonArray("items").isEmpty());
            request(404, "GET", LIST + "/status", null);
            Assertions.assertEquals(List.of("BAN_LIST_ADD", "BAN_LIST_FETCH", "BAN_LIST_EXEMPT", "BAN_LIST_RESTORE", "BAN_LIST_REMOVE"),
                    storage.getSql().queryAll("SELECT action FROM admin_audit WHERE target = ? ORDER BY id", row -> row.getString(1), ISSUER));
        }

        @Test
        @DisplayName("Revoke immediately disables a signer, rotation starts a new conditional fetch cycle")
        void testKeys() throws Exception {
            request(200, "POST", PATH, add());
            refresh();
            String endpoint = "/v1/ban-list-revocations";
            Map<String, String> retired = Map.of("publicKey", signer.publicKey(), "reason", "Compromised");
            request(200, "POST", endpoint, retired);
            Assertions.assertFalse(isBanned());
            Assertions.assertEquals("REVOKED", get(LIST + "/status").get("status").getAsString());
            request(409, "POST", endpoint, retired);
            String next = TestKeys.create().publicKey();
            request(200, "PATCH", LIST, Map.of("publicKey", next, "reason", "New key"));
            Assertions.assertEquals("PENDING", get(LIST + "/status").get("status").getAsString());
            Assertions.assertEquals(next, get(LIST + "/status").get("publicKey").getAsString());
            request(409, "PATCH", LIST, retired);
        }

        @Test
        @DisplayName("Mutation header, owner permission, field validation and denied writes are enforced")
        void testRole() {
            Assertions.assertEquals(403, api.handle("POST", PATH, "127.0.0.1", "Bearer " + token, false, "{}").status());
            Assertions.assertEquals(401, api.handle("GET", PATH, "127.0.0.1", "", false, "").status());
            request(422, "POST", PATH, Map.of("issuer", ISSUER, "url", "https://user@host/feed", "publicKey", signer.publicKey(), "reason", "Test"));
            request(200, "POST", PATH, add());
            request(409, "POST", PATH, add());
            request(422, "POST", LIST + "/exceptions", Map.of("ip", "192.0.2.1", "reason", "Test"));
            storage.getSql().update("UPDATE admin_roles SET role_name = 'ADMIN'");
            request(403, "DELETE", LIST, Map.of("reason", "Forbidden"));
            Assertions.assertFalse(get(LIST + "/status").has("url"));
            String result = storage.getSql().queryOne("SELECT result FROM admin_audit WHERE action = 'BAN_LIST_REMOVE'", row -> row.getString(1));
            Assertions.assertEquals("FORBIDDEN", result);
        }
    }
}
