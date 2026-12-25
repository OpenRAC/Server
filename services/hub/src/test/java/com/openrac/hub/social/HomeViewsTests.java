package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.hub.social.model.Activity;
import com.openrac.hub.social.model.Friendship;

/**
 * Checks what players see of their own homes and of each other.
 */

public class HomeViewsTests extends HomeFixture {

    @Nested
    @DisplayName("Friend Tests")
    class FriendTests {

        @Test
        @DisplayName("Private requests and portable proofs")
        public void testProof() {
            String invite = signed(device, "invite", 1, friend + ",500");

            request(invite);

            Assertions.assertEquals(friend, details(device).outgoing().getFirst().root());

            String accept = signed(peer, "accept", 2, readInvitation(peer));

            request(accept);

            Assertions.assertTrue(details(device).outgoing().isEmpty());

            Friendship proof = SocialJson.gson.fromJson(request(signed(peer, "proof", now, root)), Friendship.class);

            Assertions.assertEquals(invite, proof.invite());
            Assertions.assertEquals(accept, proof.accept());
            Assertions.assertEquals(log.getCertificate(device.publicKey()), proof.inviter());
            Assertions.assertEquals(log.getCertificate(peer.publicKey()), proof.recipient());
        }

        @Test
        @DisplayName("Friends learn which online game a card is from")
        public void testActivityGame() {
            request(signed(device, "invite", 1, friend + ",500"));
            request(signed(peer, "accept", 2, readInvitation(peer)));
            request(signed(device, "visible", 3, "1"));
            request(signed(device, "pulse", now, "11".repeat(16) + ",4c6f626279,683a31,1,2,5,,rac4"));

            Assertions.assertEquals("rac4", details(peer).activity().get(root).game());
        }

        @Test
        @DisplayName("A card fades from the party to online to offline")
        public void testActivity() {
            request(signed(device, "invite", 1, friend + ",500"));
            request(signed(peer, "accept", 2, readInvitation(peer)));
            request(signed(device, "visible", 3, "1"));

            String pulse = "11".repeat(16) + ",4c6f626279,683a31,1,2,5,";

            request(signed(device, "pulse", now, pulse));

            Assertions.assertEquals("h:1", details(peer).activity().get(root).server());
            Assertions.assertEquals(5, details(peer).activity().get(root).input());

            Assertions.assertEquals("", details(peer).activity().get(root).game());

            refuse(signed(device, "pulse", now, pulse + "01"));
            refuse(signed(device, "pulse", now, pulse + ",rac5"));
            now += 30;
            view(device);

            Assertions.assertEquals("h:1", details(peer).activity().get(root).server());

            now += 90;

            Activity basic = details(peer).activity().get(root);

            Assertions.assertFalse(basic.joinable());
            Assertions.assertEquals("", basic.server());
            Assertions.assertEquals("Online", basic.text());
            Assertions.assertEquals(130, basic.seen());

            now += 30;

            Assertions.assertEquals("Offline", details(peer).activity().get(root).text());

            request(signed(device, "visible", 4, "0"));

            Assertions.assertEquals(0, details(peer).activity().get(root).seen());
        }
    }
}
