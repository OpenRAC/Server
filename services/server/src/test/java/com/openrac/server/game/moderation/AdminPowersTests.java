package com.openrac.server.game.moderation;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.model.moderation.Roles;

import java.util.List;

/**
 * How long each rank may sanction a player.
 */

@DisplayName("Admin powers")
class AdminPowersTests {
    @Test
    @DisplayName("Moderators decide for a week at most, administrators for good")
    void testDurations() {
        for (Action action : List.of(Action.CHAT, Action.VOICE, Action.KEY, Action.DEVICE)) {
            Assertions.assertTrue(AdminPowers.isDurationAllowed(Roles.MODERATOR, action, 10080));
            for (int minutes : List.of(-1, 0, 10081, 43200))
                Assertions.assertFalse(AdminPowers.isDurationAllowed(Roles.MODERATOR, action, minutes));
            Assertions.assertTrue(AdminPowers.isDurationAllowed(Roles.ADMIN, action, 0));
        }
    }
}
