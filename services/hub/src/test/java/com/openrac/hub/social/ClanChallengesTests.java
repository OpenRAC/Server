package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.hub.social.model.ClanMatch;

/**
 * Checks matches that one clan's leader proposes to another's.
 */

public class ClanChallengesTests extends HomeFixture {

    @Nested
    @DisplayName("Challenge Tests")
    class ChallengeTests {

        @Test
        @DisplayName("Only the challenged leader may accept and disband removes both copies")
        public void testChallenge() {
            request(signed(device, "clan", 1, "Bolts"));
            request(signed(peer, "clan", 1, "Rockets"));

            String opponent = String.valueOf(view(peer).clan().id());

            request(signed(device, "challenge", 2, opponent));

            ClanMatch sent = view(device).clan().matches().getFirst();

            Assertions.assertEquals("Rockets", sent.opponent().name());
            Assertions.assertFalse(sent.request().accepted());

            String ticket = String.valueOf(sent.request().id());

            refuse(signed(device, "agree", 3, ticket));
            request(signed(peer, "agree", 3, ticket));

            Assertions.assertTrue(view(device).clan().matches().getFirst().request().accepted());

            request(signed(device, "cancelMatch", 4, ticket));

            Assertions.assertTrue(view(peer).clan().matches().isEmpty());

            ticks += INVITATION_TICKS;
            request(signed(device, "challenge", 5, opponent));
            request(signed(peer, "disband", 6, ""));

            Assertions.assertTrue(view(device).clan().matches().isEmpty());
        }
    }
}
