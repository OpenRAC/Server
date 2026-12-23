package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.database.MemoryHubStorage;

import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Set;

/**
 * Checks the copies of a home that one hub signs and another keeps.
 */

public class MirrorReceiverTests extends HomeFixture {
    private static final String MIRROR = "other:2";
    private static final String REPLACEMENT = "replacement:3";

    @Nested
    @DisplayName("Order Tests")
    class OrderTests {
        private final HomeState state = new HomeState();
        private MirrorReceiver receiver;

        /**
         * Gives the mirror an empty store of its own.
         * @throws GeneralSecurityException If its key cannot be created.
         */

        @BeforeEach
        public void createMirror() throws GeneralSecurityException {
            MirrorSettings settings = new MirrorSettings(MIRROR, Set.of(), Set.of(hub.publicKey()), 100, false);
            HomeVault vault = new HomeVault(new MemoryHubStorage().getHomes(), TestKeys.create());

            receiver = new MirrorReceiver(settings, new ForeignRecords(vault, new HomeQuota(log, settings.maxPlayers(), settings.localOnly())));
        }

        /**
         * @param revision The home's revision.
         */

        private void setRevision(long revision) {
            state.continueFrom(revision + 1);
        }

        /**
         * @param target The mirror's address.
         * @return The home as it is now, signed for that mirror.
         */

        private String sign(String target) {
            return MirrorImages.create(hub, log.getProfile(root), state, target).record();
        }

        /**
         * @param record What another hub sent.
         */

        private void receive(String record) {
            receiver.receive(record, identity -> {});
        }

        @Test
        @DisplayName("Failed mirror catches up with veto, migration and deletion")
        public void testCatchUp() {
            state.setHomes("", List.of("primary:1", MIRROR));
            setRevision(1);
            request(signed(device, "backup", 1, password.publicKey() + KEY_BACKUP));
            request(begin(2));

            String copy = sign(MIRROR);

            receive(copy);

            Assertions.assertEquals(now + 3 * DAY, MirrorImages.read(copy).ready());

            change(root + ":4:cancel:" + device.publicKey() + "::0", device, now);

            String conflict = sign(MIRROR);

            Assertions.assertThrows(IllegalArgumentException.class, () -> receive(conflict));

            setRevision(3);

            String update = sign(MIRROR);

            receive(update);

            Assertions.assertEquals(now + 7 * DAY, MirrorImages.read(update).blocked());
            Assertions.assertThrows(IllegalArgumentException.class, () -> receive(copy));

            setRevision(4);
            state.setHomes("", List.of("primary:1", REPLACEMENT));

            String removal = sign(MIRROR);

            receive(removal);

            Assertions.assertTrue(MirrorImages.read(removal).removed());

            change(root + ":5:delete:" + device.publicKey() + "::0", device, now);

            Assertions.assertTrue(MirrorImages.read(sign(REPLACEMENT)).removed());
            Assertions.assertThrows(IllegalArgumentException.class, () -> view(device));
        }
    }
}
