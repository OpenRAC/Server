package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Checks clans: who joins, who leads, what they read, and how they end.
 */

public class ClansTests extends HomeFixture {

    @Nested
    @DisplayName("Member Tests")
    class MemberTests {

        @Test
        @DisplayName("Clan invitations, bulletin, leadership and deletion are consistent")
        public void testLifecycle() {
            request(signed(device, "clan", 1, "Bolts"));

            long id = view(device).clan().id();

            Assertions.assertEquals(request("clan:Bolts"), request("clan:#" + id));

            inviteFriend();

            Assertions.assertTrue(view(device).clan().invited().isEmpty());
            Assertions.assertEquals(2, view(peer).clan().members().size());

            refuse(signed(peer, "notice", 5, "0,4869"));
            request(signed(device, "notice", 6, "0,4869"));

            Assertions.assertEquals("Hi", view(peer).clan().message());

            refuse(signed(device, "notice", 7, "0,41"));
            request(signed(device, "leader", 7, friend));

            Assertions.assertEquals(friend, view(peer).clan().leader());

            change(friend + ":3:delete:" + peer.publicKey() + "::0", peer, now);

            Assertions.assertEquals(root, view(device).clan().leader());
            Assertions.assertEquals(1, view(device).clan().members().size());

            request(signed(device, "disband", 9, ""));

            Assertions.assertNull(view(device).clan());
        }

        /**
         * Invites the friend, takes the invitation back, and invites again once the sender may.
         */

        private void inviteFriend() {
            request(signed(device, "clanInvite", 2, friend + ",700"));

            Assertions.assertEquals(friend, view(device).clan().invited().getFirst().root());

            String stale = readInvitation(peer);

            request(signed(device, "withdraw", 3, friend));
            refuse(signed(peer, "accept", 3, stale));

            // The hub's calendar cannot shorten the wait between invitations.
            now += 500;
            ticks = INVITATION_TICKS - 1;

            Assertions.assertEquals("quota", refuse(signed(device, "clanInvite", 4, friend + ",700")));

            now -= 500;
            ticks++;
            request(signed(device, "clanInvite", 4, friend + ",700"));
            request(signed(peer, "accept", 4, readInvitation(peer)));
        }

        @Test
        @DisplayName("Clan tags survive a join")
        public void testTag() {
            request(signed(device, "clan", 1, "Bolts,R3"));
            request(signed(device, "clanInvite", 2, friend + ",600"));
            request(signed(peer, "accept", 2, readInvitation(peer)));

            Assertions.assertEquals("R3", details(peer).tag());

            request(signed(peer, "kick", 3, friend));

            Assertions.assertEquals("", details(peer).tag());
        }
    }
}
