package com.openrac.api.service.web;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffGrants;
import com.openrac.api.TestApi;
import com.openrac.api.TestIdentity;
import com.openrac.api.WebTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.api.utils.auth.AuthenticatorCodes;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.database.identity.IdentitySessions;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.common.utils.auth.WebNetwork;

import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Approving a browser from the launcher.
 */

@DisplayName("Launcher sign-in")
class WebLauncherServiceTests extends WebTestBase {
    @Test
    @DisplayName("Only a current device can redeem the browser-bound challenge once")
    void testLauncher() {
        register("Nick");
        long id = accounts.getAccounts().find("Nick").id();
        bindNick();
        Assertions.assertEquals(id, accounts.getAccounts().find("Nick").id());
        Assertions.assertTrue(get("me").get("keyBound").getAsBoolean());
        Assertions.assertFalse(get("me").has("nameReservedUntil"));
        Assertions.assertEquals(1, get("me/devices").getAsJsonArray("items").size());
        Assertions.assertThrows(IllegalArgumentException.class, this::bindNick);
        Assertions.assertTrue(post("me/name", Map.of("name", "River")).has("link"));
        Assertions.assertEquals("openrac://rename?name=A%20b%2Bc", post("me/name", Map.of("name", "A b+c")).get("link").getAsString());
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
        Assertions.assertTrue(message.contains(HexFormat.of().formatHex(ORIGIN.getBytes(StandardCharsets.UTF_8))));

        TestIdentity identity = TestIdentity.nick();
        String fields = ":" + identity.getRoot() + ":" + identity.device().publicKey();
        String signature = identity.device().sign((message + fields).getBytes(StandardCharsets.UTF_8));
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
        String fresh = Secrets.createToken();
        post("password", Map.of("newPassword", fresh));
        request(401, "GET", "me", null);
        post("login", Map.of("name", "Nick", "password", fresh));
        Assertions.assertNull(accounts.getAccounts().find("Nick").passwordHash());
    }

    @Test
    @DisplayName("Once a key is linked, the password cannot rename, delete or open the staff panel")
    void testLinkedPassword() {
        String recovery = register("Nick").getAsJsonArray("recoveryCodes").get(0).getAsString();
        long id = accounts.getAccounts().find("Nick").id();
        Map<String, String> login = Map.of("username", "Nick", "password", password);
        StaffGrants.grant(storage, id, Role.OWNER);
        JsonObject begun = post("/auth/login", login);
        String website = bearer;
        bearer = createStaffSession(id);
        get("/auth/me");

        bindNick();
        request(401, "GET", "/auth/me", null);
        request(401, "POST", "/auth/totp/setup", createSetup(begun));
        bearer = website;
        assertLauncherRequired("/auth/login", login);
        assertLauncherRequired("/auth/web", Map.of());
        String reset = Secrets.createToken();
        bearer = "Bearer " + post("password/reset", Map.of("name", "Nick", "code", recovery, "newPassword", reset)).get("token").getAsString();
        assertLauncherRequired("/auth/web", Map.of());

        signInByLauncher();
        bearer = "Bearer " + post("/auth/totp/setup", createSetup(post("/auth/web", Map.of()))).get("token").getAsString();
        Assertions.assertEquals("owner", get("/auth/me").get("role").getAsString());
        assertLauncherRequired("/auth/login", Map.of("username", "Nick", "password", reset));

        storage.getSql().update("DELETE FROM admin_roles WHERE account_id = ?", id);
        bearer = "Bearer " + post("login", Map.of("name", "Nick", "password", reset)).get("token").getAsString();
        Assertions.assertEquals("Nick", post("me/name", Map.of("name", "River")).get("name").getAsString());
        Assertions.assertEquals("launcher_required", request(200, "DELETE", "me", Map.of("password", reset)).get("status").getAsString());
        Assertions.assertEquals(id, accounts.getAccounts().find("Nick").id());
        Assertions.assertNull(accounts.getAccounts().find("River"));
    }

    @Test
    @DisplayName("Removing a device or recovering the account ends its website and staff sessions, linking one does not")
    void testRemovedDevice() throws GeneralSecurityException {
        register("Clank");
        String other = bearer;
        register("Nick");
        long id = accounts.getAccounts().find("Nick").id();
        StaffGrants.grant(storage, id, Role.OWNER);
        bindNick();
        signInByLauncher();
        String website = bearer;
        String staff = createStaffSession(id, true);
        JsonObject begun = post("/auth/web", Map.of());
        TestIdentity identity = TestIdentity.nick();
        TestKeys second = TestKeys.create();

        identity.link(directory, second, 3, now);
        get("me");
        bearer = staff;
        get("/auth/me");

        identity.revoke(directory, second.publicKey(), 4, now);
        request(401, "GET", "/auth/me", null);
        request(401, "POST", "/auth/totp/setup", createSetup(begun));
        bearer = website;
        request(401, "GET", "me", null);

        signInByLauncher();
        get("me");
        identity.recover(directory, second.publicKey(), 5, now);
        request(401, "GET", "me", null);
        bearer = other;
        get("me");
    }

    @Test
    @DisplayName("Only entries that take a device away end sessions")
    void testRemovalEntries() {
        register("Nick");
        long id = accounts.getAccounts().find("Nick").id();
        IdentitySessions sessions = new IdentitySessions(storage.getSql());
        String entry = "openrac-log-v1:9:previous:1:" + id + ":openrac-id-v1:root:9:%s:author:value:0:signature:signature";

        for (String action : List.of("start", "claim", "migrate", "link", "pending", "cancel", "remove")) sessions.follow(entry.formatted(action));

        sessions.follow(entry.formatted("replace").replace(":1:" + id + ":", ":1:" + (id + 1) + ":"));
        get("me");
        sessions.follow(entry.formatted("replace"));
        request(401, "GET", "me", null);
    }

    @Test
    @DisplayName("A full approval table drops the earliest code and retains its neighbours")
    void testApprovalCapacity() {
        String digest = PlayerKeys.hash("network");
        for (int i = 0; i <= 4096; i++) {
            String code = Secrets.toBase32(ByteBuffer.allocate(5).putInt(i).array());
            String value = code + ":" + digest + ":" + ORIGIN;
            WebRequest start = new WebRequest(WebOperation.START, 0, 0, value, PlayerKeys.hash("poll" + i));
            Assertions.assertEquals("ok", directory.web(start, now).result());
        }
        WebRequest first = new WebRequest(WebOperation.POLL, 0, 0, "", PlayerKeys.hash("poll0"));
        WebRequest second = new WebRequest(WebOperation.POLL, 0, 0, "", PlayerKeys.hash("poll1"));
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
        Assertions.assertEquals("invalid", directory.web(new WebRequest(WebOperation.START, 0, 0, "ABCDEFGH:" + ORIGIN, key), now).result());
    }

    @Test
    @DisplayName("An unapproved launcher poll never waits on an operator transaction")
    void testPendingPoll() {
        JsonObject start = post("login/launcher", Map.of());
        bearer = "Bearer " + start.get("pollToken").getAsString();
        storage.getSql().transaction(tx -> {
            new StaffDao(tx).lock();
            Assertions.assertEquals("pending", get("login/launcher/" + start.get("id").getAsString()).get("status").getAsString());
        });
    }

    /**
     * @param path A staff sign-in.
     * @param body Its JSON body.
     */

    private void assertLauncherRequired(String path, Object body) {
        JsonObject error = request(409, "POST", path, body).getAsJsonObject("error");
        Assertions.assertEquals("LAUNCHER_REQUIRED", error.get("code").getAsString());
    }

    /**
     * @param challenge A staff sign-in that asks for a new authenticator.
     * @return The request that sets one up.
     */

    private static Map<String, String> createSetup(JsonObject challenge) {
        String code = AuthenticatorCodes.create(TestApi.readSeed(challenge), System.currentTimeMillis() / 30000);
        return Map.of("challenge", challenge.get("challenge").getAsString(), "code", code);
    }
}
