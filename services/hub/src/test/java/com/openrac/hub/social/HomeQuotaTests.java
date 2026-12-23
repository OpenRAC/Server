package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Checks how many players a hub takes, and how much each may store.
 */

public class HomeQuotaTests extends HomeFixture {

    @Nested
    @DisplayName("Quota Tests")
    class QuotaTests {

        @Test
        @DisplayName("A full home rolls back both ends and still accepts existing players")
        public void testFullHub() {
            MirrorSettings settings = new MirrorSettings("", Set.of(), Set.of(), 1, true);
            SocialHomes homes = new SocialHomes(hub, log, storage.getHomes(), settings, () -> ticks);
            Consumer<String> send = text -> homes.request(text, now, (identity, action, candidate, method, time) -> Assertions.fail());

            Assertions.assertThrows(IllegalArgumentException.class, () -> send.accept(signed(device, "invite", 1, friend + ",500")));

            send.accept(signed(device, "visible", 1, "1"));

            Assertions.assertThrows(IllegalArgumentException.class, () -> send.accept(signed(peer, "visible", 1, "0")));

            send.accept(signed(device, "profile", 2, "4e69636b;hub.test:7177"));

            String blob = signed(device, "blob", 3, Base64.getEncoder().encodeToString(new byte[2700]));

            Assertions.assertTrue(blob.length() < 4096);
            Assertions.assertThrows(IllegalArgumentException.class, () -> send.accept(blob));

            send.accept(signed(device, "blob", 3, Base64.getEncoder().encodeToString(new byte[120])));
        }

        @Test
        @DisplayName("Only players registered here count, and one home has one size limit")
        public void testLimits() {
            HomeQuota quota = new HomeQuota(log, 2, true);

            quota.requireForeign(root);

            Assertions.assertThrows(IllegalArgumentException.class, () -> quota.requireForeign("12".repeat(32)));

            HomeQuota.requireSize("a".repeat(4094), "b", "c");

            Assertions.assertThrows(IllegalArgumentException.class, () -> HomeQuota.requireSize("a".repeat(4094), "bb", "c"));
        }
    }
}
