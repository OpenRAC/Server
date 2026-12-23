package com.openrac.api.service.web;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffGrants;
import com.openrac.api.TestApi;
import com.openrac.api.WebTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.api.service.moderation.GameActionService;
import com.openrac.api.utils.TimeUtils;
import com.openrac.api.utils.auth.AuthenticatorCodes;
import com.openrac.common.moderation.Policies;
import com.openrac.common.net.packets.model.moderation.ActionSubmission;
import com.openrac.common.net.packets.model.moderation.GameAction;
import com.openrac.common.net.packets.model.moderation.GameOperation;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.net.packets.model.policy.ServerPolicy;
import com.openrac.common.utils.auth.PlayerKeys;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sanctions, appeals and the staff who decide them.
 */

@DisplayName("Sanctions and staff")
class WebSanctionServiceTests extends WebTestBase {
    @Test
    @DisplayName("Regional authority expires online and device sanctions disclose only their target")
    void testGameAuthority() {
        register("Moss");
        String moderator = bearer;
        register("River");
        String scope = PlayerKeys.hash("official");
        StaffGrants.grant(storage, 1, Role.MODERATOR, scope);
        Assertions.assertEquals("FORBIDDEN", banDevice(PlayerKeys.hash("another"), 60));
        Assertions.assertEquals("FORBIDDEN", banDevice(scope, 0));
        Assertions.assertEquals("FORBIDDEN", banDevice(scope, 604801));

        // Regional authority reaches neither staff nor other regions.
        StaffGrants.grant(storage, 2, Role.MODERATOR, "");
        Assertions.assertEquals("FORBIDDEN", banDevice(scope, 60));
        ServerPolicy policy = Policies.load(storage.getSql());
        Assertions.assertEquals(Roles.MODERATOR, policy.forScope(scope, true).role(2));
        Assertions.assertEquals(Roles.PLAYER, policy.forScope(scope, false).role(2));
        StaffGrants.revoke(storage, 2);
        Assertions.assertEquals("OK", banDevice(scope, 604800));
        JsonObject sanction = get("me/sanctions").getAsJsonArray("items").get(0).getAsJsonObject();
        Assertions.assertEquals("ban", sanction.get("kind").getAsString());
        Assertions.assertFalse(sanction.toString().contains(PlayerKeys.hash("test install")));

        bearer = moderator;
        Assertions.assertTrue(get("me/sanctions").getAsJsonArray("items").isEmpty());
        request(404, "POST", "me/appeals", Map.of("sanction", sanction.get("id").getAsString(), "message", "Review"));

        bearer = enroll(post("/auth/login", Map.of("username", "Moss", "password", password)));
        get("/reports");
        request(403, "PUT", "/admins", Map.of("account", 2, "role", "viewer"));
        request(403, "POST", "/bans", Map.of("target", "account", "value", "2", "duration", 604801, "reason", "Conduct"));
        storage.getSql().update("UPDATE staff_policy SET expires = ? WHERE account_id = 1", System.currentTimeMillis() - 1);
        request(401, "GET", "/auth/me", null);
        Assertions.assertEquals(Roles.PLAYER, Policies.load(storage.getSql()).forScope(scope, true).role(1));
        Assertions.assertEquals("FORBIDDEN", banDevice(scope, 60));
    }

    @Test
    @DisplayName("A website login can enroll staff but cannot skip TOTP or appeal another player's mute")
    void testStaff() {
        register("OwnerOne");
        StaffGrants.grant(storage, 1, Role.OWNER);
        request(401, "GET", "/auth/me", null);
        String owner = enroll(post("/auth/web", Map.of()));

        register("Nick");
        String nick = bearer;
        register("Visitor");
        String visitor = bearer;
        
        bearer = owner;
        String scope = PlayerKeys.hash("game");
        String mute = post("/players/3/mute", Map.of("duration", 600)).get("id").getAsString();
        request(200, "PUT", "/admins", Map.of("account", 2, "role", "moderator", "scopes", List.of(scope),
                "expiresAt", TimeUtils.toIso(System.currentTimeMillis() + 60000)));
        ServerPolicy policy = Policies.load(storage.getSql());
        Assertions.assertEquals(Roles.MODERATOR, policy.forScope(scope).role(2));
        Assertions.assertEquals(Roles.PLAYER, policy.forScope(PlayerKeys.hash("elsewhere")).role(2));
        Assertions.assertEquals(1, get("/admins/2/history").getAsJsonArray("items").size());
        request(422, "PUT", "/admins", Map.of("account", 2, "role", "admin", "scopes", List.of("x")));
        request(422, "PUT", "/admins", Map.of("account", 2, "role", "admin", "scopes", List.of(scope, scope)));
        request(403, "DELETE", "/admins", Map.of("account", 1));
        request(422, "PUT", "/admins", Map.of("account", 2, "role", "admin", "expiresAt", TimeUtils.toIso(1)));

        bearer = nick;
        request(404, "POST", "me/appeals", Map.of("sanction", mute, "message", "No"));

        bearer = visitor;
        Map<String, String> appeal = Map.of("sanction", mute, "message", "Check the replay");
        String ticket = post("me/appeals", appeal).get("id").getAsString();
        request(409, "POST", "me/appeals", appeal);

        bearer = owner;
        post("/appeals", Map.of("id", ticket, "accept", true, "reason", "Reviewed"));
        request(200, "DELETE", "/admins", Map.of("account", 2));
        Assertions.assertEquals(Roles.PLAYER, Policies.load(storage.getSql()).forScope(scope).role(2));

        bearer = visitor;
        Assertions.assertTrue(get("me").getAsJsonArray("sanctions").isEmpty());
    }

    /**
     * Has Moss ban River's installation from a game server.
     * @param scope The server's scope.
     * @param duration The length in seconds, or 0 for a permanent ban.
     * @return The hub's answer.
     */

    private String banDevice(String scope, int duration) {
        GameAction action = new GameAction(UUID.randomUUID().toString(), GameOperation.BAN_DEVICE, 1, 10, Roles.OWNER, 2, 20, Roles.PLAYER,
                PlayerKeys.hash("test install"), "", duration, "Conduct", List.of(), "OK");

        GameActionService actions = api.getServices().getModerationServices().getGameActions();
        return actions.accept(storage.getSql(), new ActionSubmission(1, scope, action), System.currentTimeMillis());
    }

    /**
     * Finishes a first staff sign-in with a new authenticator.
     * @param login The answer that asks for enrollment.
     * @return The staff session's Authorization header.
     */

    private String enroll(JsonObject login) {
        String code = AuthenticatorCodes.create(TestApi.readSeed(login), System.currentTimeMillis() / 30000);
        JsonObject session = post("/auth/totp/setup", Map.of("challenge", login.get("challenge").getAsString(), "code", code));

        return "Bearer " + session.get("token").getAsString();
    }
}
