package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.utils.auth.PlayerKeys;

import java.util.Map;

/**
 * Banning players, and lifting it.
 */

@DisplayName("Bans")
class BanControllerTests extends StaffTestBase {
    private static final int WEEK = 604800;

    @BeforeEach
    void prepare() {
        connect();
        setRole(Role.MODERATOR);
    }

    @Test
    @DisplayName("A moderator needs a reason, bans for seven days at most, and servers hear of it at once")
    void testModeratorBan() {
        request(422, "POST", "bans", Map.of("target", "account", "value", "2", "duration", 3));
        request(403, "POST", "bans", Map.of("target", "account", "value", "2", "duration", WEEK + 1, "reason", "Flood"));
        String ban = post("bans", Map.of("target", "account", "value", "2", "duration", WEEK, "reason", "Flood")).get("id").getAsString();
        Assertions.assertTrue(hub.getLastCommand().policy().limits(PLAYER, "", null).banned());
        request(200, "DELETE", "bans/" + ban, Map.of("reason", "Resolved"));
        Assertions.assertFalse(hub.getLastCommand().policy().limits(PLAYER, "", null).banned());
    }

    @Test
    @DisplayName("Only an administrator bans for good")
    void testPermanentBan() {
        String key = PlayerKeys.hash(Secrets.createToken());
        Map<String, Object> permanent = Map.of("target", "player_key", "value", key, "permanent", true, "reason", "Review");
        request(403, "POST", "bans", permanent);
        setRole(Role.ADMIN);
        post("bans", permanent);
        Assertions.assertTrue(hub.getLastCommand().policy().limits(0, key, null).banned());
    }
}
