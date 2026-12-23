package com.openrac.common.net.packets.model.moderation;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The hierarchy of ranks and what each may do to another.
 */

@DisplayName("Roles")
class RolesTests {
    @Test
    @DisplayName("Moderator wire compatibility and rank")
    void testModerator() {
        Assertions.assertEquals(0, Roles.MODERATOR.wire(4095));
        Assertions.assertEquals(5, Roles.MODERATOR.wire(8191));
        Assertions.assertEquals(3, Roles.ADMIN.wire(8191));
        Assertions.assertEquals(4, Roles.OWNER.wire(4095));
        Assertions.assertEquals(Roles.MODERATOR, Roles.resolve(Roles.MODERATOR, true, true));
        Assertions.assertEquals(Roles.ADMIN, Roles.MODERATOR.strongest(Roles.ADMIN));
    }

    @Test
    @DisplayName("Election and delegation never elevate the target")
    void testElectionAndDelegationNeverElevateTheTarget() {
        for (Roles actor : Roles.values()) {
            for (Roles subject : Roles.values()) {
                for (GameOperation action : GameOperation.values()) Assertions.assertFalse(actor.permits(action, subject, true));
                Assertions.assertTrue(actor.permits(GameOperation.REPORT, subject, false));
                Assertions.assertEquals(actor.rank() > subject.rank(), actor.permits(GameOperation.KICK, subject, false));
                Assertions.assertEquals(actor.rank() > subject.rank() && actor.rank() >= Roles.MODERATOR.rank(),
                        actor.permits(GameOperation.MUTE_CHAT, subject, false));
                Assertions.assertEquals(actor == Roles.OWNER && subject.rank() < Roles.ADMIN.rank(), actor.permits(GameOperation.GRANT, subject, false));
                Assertions.assertEquals(actor == Roles.OWNER && subject == Roles.ADMIN, actor.permits(GameOperation.REVOKE, subject, false));
                Assertions.assertEquals(actor == Roles.OWNER && subject != Roles.OWNER, actor.permits(GameOperation.BAN_PREFIX, subject, false));
            }
        }
        Assertions.assertEquals(Roles.CREATOR, Roles.resolve(Roles.PLAYER, true, true));
        Assertions.assertEquals(Roles.HOST, Roles.resolve(Roles.PLAYER, false, true));
        Assertions.assertEquals(Roles.ADMIN, Roles.resolve(Roles.ADMIN, true, true));
    }
}
