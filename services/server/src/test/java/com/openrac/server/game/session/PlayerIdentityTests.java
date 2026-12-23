package com.openrac.server.game.session;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.server.game.party.PartyPolicy;

import java.util.Set;

/**
 * Checks what a player is blocked and allowed by, with and without a key of its own.
 */

@DisplayName("Player Identity Tests")
class PlayerIdentityTests {
    private final Session guest = new Session(new EmbeddedChannel(), "player", true, true, true);
    private final Session other = new Session(new EmbeddedChannel(), "player", true, true, true);

    /**
     * Closes both connections and forgets the server's key.
     */

    @AfterEach
    void close() {
        ((EmbeddedChannel) guest.getChannel()).finishAndReleaseAll();
        ((EmbeddedChannel) other.getChannel()).finishAndReleaseAll();
        ServerKeys.install(null);
    }

    @Test
    @DisplayName("A guest's block survives a reconnect on one server, and never lets anybody in")
    void testGuestBlock() throws Exception {
        String install = "c".repeat(64);

        ServerKeys.install(TestKeys.create());
        guest.identify("Player", "", install, 0);
        other.identify("Returning", "", install, 0);

        String key = guest.getContactKey();

        Assertions.assertTrue(key.matches("[a-f0-9]{64}"));
        Assertions.assertNotEquals(install, key);
        Assertions.assertEquals(key, other.getContactKey());
        Assertions.assertTrue(other.getPlayerKey().isEmpty());

        PartyPolicy deny = new PartyPolicy(0, 31, 63, Set.of(key), Set.of(), null);
        PartyPolicy allow = new PartyPolicy(0, 31, 63, Set.of(), Set.of(key), null);

        Assertions.assertFalse(deny.permits(other));
        Assertions.assertFalse(allow.permits(other));

        // Another server's key gives the device another contact key.
        ServerKeys.install(TestKeys.create());
        other.identify("Returning", "", install, 0);
        Assertions.assertNotEquals(key, other.getContactKey());
        Assertions.assertTrue(deny.permits(other));

        // The list means the player whose own key it is.
        other.identify("Member", key, install, 4);
        Assertions.assertEquals(key, other.getContactKey());
        Assertions.assertTrue(allow.permits(other));
    }
}
