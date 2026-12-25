package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.database.social.FriendshipRow;
import com.openrac.common.utils.auth.PlayerKeys;

import java.util.List;

/**
 * Checks friends and blocks between two homes, and the pairs taken over from before homes existed.
 */

public class FriendshipsTests extends HomeFixture {

    @Nested
    @DisplayName("Import Tests")
    class ImportTests {

        @Test
        @DisplayName("Legacy pairs wait for both ids and never reappear after removal")
        public void testLegacyPairs() {
            long first = log.getProfile(root).id();
            long second = log.getProfile(friend).id();
            SocialHomes homes = new SocialHomes(hub, log, storage.getHomes(), MirrorSettings.load(), () -> ticks);

            homes.importFriendships(List.of(new FriendshipRow(first, 999)), now);

            Assertions.assertTrue(view(device).friends().isEmpty());

            List<FriendshipRow> pairs = List.of(new FriendshipRow(Math.min(first, second), Math.max(first, second)));

            homes.importFriendships(pairs, now);
            reopenDirectory();

            Assertions.assertEquals(friend, view(device).friends().getFirst().root());
            Assertions.assertEquals(root, view(peer).friends().getFirst().root());

            request(signed(peer, "revoke", 2, root));
            new SocialHomes(hub, log, storage.getHomes(), MirrorSettings.load(), () -> ticks).importFriendships(pairs, now);
            reopenDirectory();

            Assertions.assertTrue(view(device).friends().isEmpty());
        }
    }

    @Nested
    @DisplayName("Block Tests")
    class BlockTests {

        @Test
        @DisplayName("Unknown keys can be blocked")
        public void testUnknownKey() {
            String guest = "be".repeat(32);

            request(signed(device, "block", 1, guest));

            Assertions.assertEquals(guest, view(device).blocks().getFirst().root());
            Assertions.assertTrue(directory.isBlocked(root, guest));
            Assertions.assertTrue(directory.isBlocked(guest, root));
            Assertions.assertFalse(directory.isBlocked(friend, guest));

            request(signed(device, "unblock", 2, guest));

            Assertions.assertFalse(directory.isBlocked(root, guest));
        }
    }

    @Nested
    @DisplayName("Friend Tests")
    class FriendTests {

        @Test
        @DisplayName("Signed pair, revocation, spam and invisible lease")
        public void testPair() {
            String invite = signed(device, "invite", 1, friend + ",700");

            request(invite);
            now += 6;

            refuse(signed(device, "invite", 2, friend + ",800"));
            refuse(signed(peer, "accept", 2, PlayerKeys.hash(invite + "x")));

            request(signed(peer, "accept", 2, PlayerKeys.hash(invite)));

            Assertions.assertFalse(view(peer).friends().getFirst().online());

            request(signed(device, "visible", 3, "1"));
            view(device);

            Assertions.assertTrue(view(peer).friends().getFirst().online());

            now += 120;

            Assertions.assertFalse(view(peer).friends().getFirst().online());

            view(device);
            request(signed(device, "visible", 4, "0"));

            Assertions.assertFalse(view(peer).friends().getFirst().online());

            ticks += INVITATION_TICKS;
            checkJoinInvitation();

            now += 10;

            Assertions.assertTrue(view(peer).inbox().isEmpty());

            request(signed(peer, "revoke", 4, root));

            Assertions.assertTrue(view(device).friends().isEmpty());

            request(signed(peer, "block", 5, root));
            refuse(signed(device, "invite", 8, friend + ",800"));

            Assertions.assertEquals(1, view(peer).blocks().size());
        }

        /**
         * Invites the friend into a party, which needs a real address, a room code and a near deadline.
         */

        private void checkJoinInvitation() {
            String location = "play.example.org:7770 ABC234";

            refuse(signed(device, "join", 5, friend + ",230," + toHex("play.example.org:7770 ABC012")));
            refuse(signed(device, "join", 5, friend + ",230,6869"));
            refuse(signed(device, "join", 5, friend + ",827," + toHex(location)));
            refuse(signed(device, "join", 5, friend + ",230," + toHex(location + " rac5")));

            request(signed(device, "join", 5, friend + ",230," + toHex(location + " rac4")));

            Assertions.assertEquals(location + " rac4", view(peer).inbox().getFirst().text());
        }
    }
}
