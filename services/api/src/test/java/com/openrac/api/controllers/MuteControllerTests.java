package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;

import java.util.Map;

/**
 * Silencing a player on every server.
 */

@DisplayName("Mutes")
class MuteControllerTests extends StaffTestBase {
    @Test
    @DisplayName("A moderator's mute reaches the servers at once")
    void testMute() {
        connect();
        setRole(Role.MODERATOR);
        post("players/2/mute", Map.of("duration", 60, "voice", false));
        Assertions.assertTrue(hub.getLastCommand().policy().limits(PLAYER, "", null).chat() > 0);
    }
}
