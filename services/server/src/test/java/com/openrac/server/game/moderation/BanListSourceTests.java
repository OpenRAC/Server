package com.openrac.server.game.moderation;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.moderation.BanList;
import com.openrac.common.utils.auth.ServerKey;

import java.security.KeyPairGenerator;
import java.util.List;

/**
 * Which releases of a ban list the server accepts.
 */

@DisplayName("Ban list source")
class BanListSourceTests {
    @Test
    @DisplayName("Subscriptions and rollback")
    void testSubscriptionsAndRollback() throws Exception {
        ServerKey signer = new ServerKey.Jdk(KeyPairGenerator.getInstance("Ed25519").generateKeyPair());
        BanListSource source = new BanListSource("test", signer.publicKey(), "https://one.test/list", "https://one.test/report");
        BanList list = new BanList("test", 2, 100, 200, List.of(new BanList.Entry(Players.PLAYER_KEY, BanList.Action.BAN, "Spam", 100, 80, "Appeal", false)));
        Assertions.assertEquals(list, source.verify(list.sign(signer), null, 110));
        Assertions.assertThrows(IllegalArgumentException.class, () -> source.verify(list.sign(signer), null, 200));
        Assertions.assertThrows(IllegalArgumentException.class, () -> source.verify(list.sign(signer),
                new BanList("test", 3, 110, 250, List.of()), 120));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new BanListSource("test", signer.publicKey(), "http://test", ""));
    }
}
