package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.social.ClanSummary;
import com.openrac.common.net.packets.model.social.RecoverySummary;
import com.openrac.common.net.packets.model.social.SocialOperation;
import com.openrac.common.net.packets.model.social.SocialRequest;
import com.openrac.hub.directory.Directory;

/**
 * Checks what operators may see and end: clans, their notices and recoveries that wait.
 */

public class SocialAdministrationTests extends HomeFixture {

    @Nested
    @DisplayName("Recovery Tests")
    class RecoveryTests {

        @Test
        @DisplayName("Administrative cancellation is ordered, sealed and replayable")
        public void testCancel() {
            request(signed(device, "backup", 1, password.publicKey() + KEY_BACKUP));
            request(begin(2));

            long id = log.getProfile(root).id();
            SocialRequest query = new SocialRequest(SocialOperation.RECOVERY, id, 0, 0, 0, 1);
            RecoverySummary wait = directory.administer(query, now).recoveries().getFirst();

            Assertions.assertEquals("WAITING", wait.state());
            Assertions.assertEquals("PASSWORD", wait.method());
            Assertions.assertFalse(wait.toString().contains(password.publicKey()));

            SocialRequest cancel = new SocialRequest(SocialOperation.CANCEL_RECOVERY, id, wait.revision(), 0, 0, 1);

            Assertions.assertEquals("OK", administer(cancel));
            Assertions.assertEquals("STALE_REVISION", administer(cancel));

            Directory restarted = new Directory(storage, hub, () -> ticks);

            Assertions.assertEquals("VETOED", restarted.administer(query, now).recoveries().getFirst().state());

            now += 3 * DAY;
            refuse(complete(4));
        }
    }

    @Nested
    @DisplayName("Clan Tests")
    class ClanTests {
        private static final SocialRequest QUERY = new SocialRequest(SocialOperation.CLANS, 0, 0, 0, 0, 10);

        /**
         * @return The only clan, as operators see it now.
         */

        private ClanSummary findClan() {
            return directory.administer(QUERY, now).clans().getFirst();
        }

        @Test
        @DisplayName("Clan changes affect every member and stale commands cannot disband")
        public void testClan() {
            request(signed(device, "clan", 1, "Bolts"));
            request(signed(device, "clanInvite", 2, friend + ",700"));
            request(signed(peer, "accept", 2, readInvitation(peer)));
            request(signed(device, "notice", 4, "0,4869"));

            ClanSummary clan = findClan();

            Assertions.assertEquals("Hi", clan.notice());
            Assertions.assertFalse(clan.toString().contains(friend));

            long id = clan.id();
            SocialRequest clear = new SocialRequest(SocialOperation.CLEAR_NOTICE, id, clan.revision(), 0, 0, 1);

            Assertions.assertEquals("OK", administer(clear));
            Assertions.assertTrue(view(peer).clan().message().isEmpty());
            Assertions.assertEquals("STALE_REVISION", administer(clear));

            long member = log.getProfile(friend).id();
            long cleared = findClan().revision();

            request(signed(device, "leader", view(device).revision() + 1, friend));

            Assertions.assertEquals("STALE_REVISION", administer(new SocialRequest(SocialOperation.DISBAND, id, cleared, 0, 0, 1)));
            Assertions.assertEquals("OK", administer(new SocialRequest(SocialOperation.REMOVE_MEMBER, id, findClan().revision(), member, 0, 1)));
            Assertions.assertNull(view(peer).clan());
            Assertions.assertEquals("OK", administer(new SocialRequest(SocialOperation.DISBAND, id, findClan().revision(), 0, 0, 1)));
            Assertions.assertNull(view(device).clan());
        }
    }

    /**
     * @param request An operator's request.
     * @return Its outcome.
     */

    private String administer(SocialRequest request) {
        return directory.administer(request, now).result();
    }
}
