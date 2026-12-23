package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.database.MemoryHubStorage;
import com.openrac.hub.directory.Directory;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;

/**
 * Checks a player who moves to another hub and takes the friends along.
 */

public class RelocationTests extends HomeFixture {

    @Nested
    @DisplayName("Move Tests")
    class MoveTests {

        @Test
        @DisplayName("A replacement home checks the paper route and both decisions without the old home")
        public void testMove() throws GeneralSecurityException {
            String invite = signed(device, "invite", 1, friend + ",500");

            request(invite);

            String accept = signed(peer, "accept", 2, readInvitation(peer));

            request(accept);

            String certificate = log.getCertificate(device.publicKey());
            String pair = String.join("\n", hub.publicKey(), "100", invite, accept, certificate, log.getCertificate(peer.publicKey()));
            ServerKey paper = TestKeys.fixture(1, root);
            TestKeys replacement = TestKeys.create();
            String body = String.join("|", "openrac-route-v1", root, "21", replacement.publicKey(), device.publicKey(), "new:77");
            String route = body + "|" + sign(paper, body);
            String publish = "publish:" + certificate + "~";

            request(publish + route);

            String old = body.replace("|21|", "|20|");

            refuse(publish + old + "|" + sign(paper, old));
            reopenDirectory();

            Assertions.assertTrue(request(signed(peer, "visit", now, root)).contains(route));

            openReplacement(replacement, certificate);
            refuse("move:" + route.replace("new:", "other:"));
            request("move:" + route);
            refuse("move:" + route);

            Assertions.assertEquals(21, view(device).revision());

            request(signed(device, "profile", 22, toHex(log.getProfile(root).getDisplayName()) + ";new:77"));
            checkCarriedFriend(pair);
        }

        /**
         * Makes an empty hub the one under test.
         * @param replacement Its key.
         * @param certificate The moving device's certificate, all it learns from the old hub.
         */

        private void openReplacement(TestKeys replacement, String certificate) {
            directory = new Directory(new MemoryHubStorage(), replacement);
            log = directory.getLog();
            directory.request("apply:" + certificate, "", now);
        }

        /**
         * Brings the friend along, whose own home stays on the old hub.
         * @param pair Both signed decisions and both certificates.
         */

        private void checkCarriedFriend(String pair) {
            refuse(signed(device, "pair", 23, encode(pair.replace(",500", ",501"))));
            request(signed(device, "pair", 23, encode(pair)));

            Assertions.assertEquals(friend, view(device).friends().getFirst().root());
            Assertions.assertEquals(hub.publicKey(), details(device).carried().get(friend));

            request(signed(device, "visible", 24, "1"));
            view(device);

            Assertions.assertTrue(request(signed(peer, "visit", now, root)).contains("Online"));

            request(signed(device, "block", 25, friend));

            Assertions.assertFalse(request(signed(peer, "visit", now, root)).contains("Online"));
            Assertions.assertTrue(view(device).friends().isEmpty());
        }

        /**
         * @param text An ASCII text.
         * @return It in Base64.
         */

        private static String encode(String text) {
            return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.US_ASCII));
        }
    }
}
