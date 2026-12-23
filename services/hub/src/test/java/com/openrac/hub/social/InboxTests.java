package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.social.model.InvitationKind;
import com.openrac.hub.social.model.SocialAction;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.SocialConstants;

/**
 * Checks the invitations that wait in a home.
 */

public class InboxTests {

    @Nested
    @DisplayName("Capacity Tests")
    class CapacityTests {

        @Test
        @DisplayName("Full inbox reuses expired slots only")
        public void testFull() {
            Inbox inbox = new Inbox();
            long now = 100;

            for (int i = 0; i < SocialConstants.MAX_INVITATIONS; i++)
                inbox.deliver(InvitationKind.FRIEND, new SocialCommand("peer" + i, "", SocialAction.INVITE, 1, "", "signed" + i), "", now, now + 60);

            SocialCommand extra = new SocialCommand("extra", "", SocialAction.INVITE, 1, "", "one more");

            Assertions.assertThrows(IllegalArgumentException.class, () -> inbox.deliver(InvitationKind.FRIEND, extra, "", now, now + 60));
            Assertions.assertThrows(IllegalArgumentException.class, () -> inbox.take(PlayerKeys.hash("signed0"), now + 60));

            inbox.deliver(InvitationKind.FRIEND, extra, "", now + 60, now + 61);

            Assertions.assertEquals(1, inbox.getAll().size());
        }
    }
}
