package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.values.Denial;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.SessionTestCase;
import com.openrac.server.controllers.ReservationController;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.game.session.Session;

import java.util.Arrays;
import java.util.Set;

/**
 * Checks a creator's rules on round trips, devices and controllers.
 */

@DisplayName("Party Policy Tests")
class PartyPolicyTests extends SessionTestCase {
    @Test
    @DisplayName("Host RTT plus join RTT checked again on confirm, including expiry")
    void testPingRule() {
        Session host = open(), guest = open();
        host.getClient().setExtensions(CapabilityConstants.EXT_FILTERS | CapabilityConstants.EXT_ADMIN);
        guest.getClient().setExtensions(host.getClient().getExtensions());
        PartyPolicy policy = PartyPolicy.open.readRules(new InputBuffer(new byte[]{0, 100, 0, 1}));
        ReservationController.open(host, "", FAMILY, 1, 3, policy);
        Party party = host.getParty();
        long now = Clock.now();
        Assertions.assertEquals(Denial.MEASURING, policy.getDenial(guest, host, now));
        host.getLatency().echo(host.getLatency().challenge(now - 40), now);
        guest.getLatency().echo(guest.getLatency().challenge(now - 60), now);
        Assertions.assertEquals(Denial.NONE, policy.getDenial(guest, host, now));
        Assertions.assertEquals(Denial.MEASURING, policy.getDenial(guest, host, now + 15001));
        ReservationController.request(guest, FAMILY, 1, party.getCode(), party.getSettings().getRevision(), "");
        InputBuffer answer = read(guest);
        Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), answer.readUnsignedByte());
        guest.getLatency().echo(guest.getLatency().challenge(now - 61), now);
        ReservationController.confirm(guest, answer.readLong(), now);
        Assertions.assertNull(guest.getParty());
        InputBuffer refusal = read(guest);
        Assertions.assertEquals(Opcodes.Error.FILTERED.ordinal(), refusal.readUnsignedByte());
        Assertions.assertEquals("ping", refusal.readString());
        byte[] row = PartyListing.serialize(party, guest, 1, now).toByteArray();
        Assertions.assertArrayEquals(new byte[]{-1, -1, 0, 100, 0, 1, 5}, Arrays.copyOfRange(row, row.length - 7, row.length));
    }

    @Test
    @DisplayName("Platform subsets and pads with touch are independent")
    void testSubsets() {
        Session host = open(), guest = open();
        PartyPolicy policy = new PartyPolicy(0, 5, 47, Set.of(), Set.of(), null);
        for (int platform = 0; platform < 5; platform++) {
            for (int input = 0; input < 6; input++) {
                guest.setCard(new PlayerCard(platform, "", input, "", "", false, "none", false));
                Denial expected = platform != 0 && platform != 2 ? Denial.PLATFORM : input == 4 ? Denial.INPUT : Denial.NONE;
                Assertions.assertEquals(expected, policy.getDenial(guest, host, 0));
            }
        }
    }
}
