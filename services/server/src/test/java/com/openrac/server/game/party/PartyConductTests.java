package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.utils.Clock;
import com.openrac.common.utils.logger.DebugLevel;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.SessionTestCase;
import com.openrac.server.controllers.MembershipController;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.controllers.ResumeController;
import com.openrac.server.game.session.Session;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

/**
 * Checks what a host removing a member that dropped counts as.
 */

@DisplayName("Party Conduct Tests")
class PartyConductTests extends SessionTestCase {
    @Test
    @DisplayName("Only the host can remove another held seat and prevent its resume")
    void testHostRemovesAwaySeat() {
        Session host = open(), peer = open(), other = open();
        PartyController.create(host, "", FAMILY, 1, 4);
        Party party = host.getParty();
        MembershipController.join(peer, party.getCode(), FAMILY, 1);
        MembershipController.join(other, party.getCode(), FAMILY, 1);
        ResumeController.suspend(peer, Clock.now());
        Assertions.assertEquals(KickReason.HOST_AWAY, party.getConduct().getKickReason(host, peer));
        MembershipController.kick(other, peer.getId());
        Assertions.assertSame(party, peer.getParty());
        DebugLevel previous = Log.getLevel();
        PrintStream console = System.out;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PrintStream capture = new PrintStream(bytes)) {
            Log.setLevel(DebugLevel.VERBOSE);
            System.setOut(capture);
            MembershipController.kick(host, peer.getId());
        } finally {
            System.setOut(console);
            Log.setLevel(previous);
        }
        Assertions.assertTrue(bytes.toString().contains("INFO"));
        Assertions.assertTrue(bytes.toString().contains("reason=HOST_AWAY"));
        Assertions.assertNull(peer.getParty());
        Assertions.assertTrue(party.getSanctions().isKicked(peer));
        Assertions.assertNull(ResumeController.resume(open(), party.getCode(), peer.getId(), peer.getPresence().getResumeToken(), -1));
    }
}
