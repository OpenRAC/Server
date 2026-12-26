package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.SessionTestCase;
import com.openrac.server.controllers.MembershipController;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.controllers.ReservationController;
import com.openrac.server.game.session.Session;

import java.nio.ByteBuffer;

/**
 * Checks who may enter a match that runs, which slot the newcomer gets and who may ask the host
 * for the state of the match.
 */

@DisplayName("Late Join Tests")
class LateJoinTests extends SessionTestCase {
    private static final int LATE = CapabilityConstants.EXT_FILTERS | CapabilityConstants.EXT_LATE_JOIN;

    private final Session host = open(LATE);
    private Party party;

    /**
     * Opens a room of three slots.
     */

    @BeforeEach
    void openRoom() {
        PartyController.create(host, "game", FAMILY, 1, 3);
        party = host.getParty();
    }

    /**
     * @param extensions What the client's game can do.
     * @return A session of that game.
     */

    private Session open(int extensions) {
        Session session = open();

        session.getClient().setExtensions(extensions);

        return session;
    }

    /**
     * @param session A session outside the room.
     * @return Whether the room's running match would take it.
     */

    private boolean isTaken(Session session) {
        return AdmissionRules.takesNewcomer(party, session);
    }

    /**
     * Lets a session into the room.
     * @param session A session outside the room.
     */

    private void join(Session session) {
        MembershipController.join(session, party.getCode(), FAMILY, 1);
        Assertions.assertSame(party, session.getParty());
    }

    @Test
    @DisplayName("A running match takes a player only when the host and every game allow it")
    void testAdmission() {
        party.setState(MatchState.STARTED, false);
        Assertions.assertFalse(isTaken(open(LATE)));

        party.setState(MatchState.STARTED, true);
        Assertions.assertTrue(isTaken(open(LATE)));
        Assertions.assertFalse(isTaken(open(CapabilityConstants.EXT_FILTERS)));

        // One older game in the room keeps the door shut.
        party.setState(MatchState.STAGING, false);
        join(open(CapabilityConstants.EXT_FILTERS));
        party.setState(MatchState.STARTED, true);
        Assertions.assertFalse(isTaken(open(LATE)));
    }

    @Test
    @DisplayName("Only a game that joins late reads the listing's new flag")
    void testListing() {
        party.setState(MatchState.STARTED, true);
        byte[] old = PartyListing.serialize(party, open(CapabilityConstants.EXT_FILTERS), 1, 0).toByteArray();
        byte[] late = PartyListing.serialize(party, open(LATE), 1, 0).toByteArray();
        int changed = 0;

        // The two rows differ in the flags byte alone.
        for (int i = 0; i < old.length; i++) changed += (old[i] ^ late[i]) & 0xFF;

        Assertions.assertEquals(RoomConstants.LIST_OPEN_MATCH, changed);
    }

    @Test
    @DisplayName("A newcomer takes a leaver's slot only when no other is left")
    void testSlots() {
        Session leaver = open(LATE), first = open(LATE), second = open(LATE);
        join(leaver);
        party.setState(MatchState.STARTED, true);
        MembershipController.leave(leaver);

        join(first);
        Assertions.assertEquals(2, party.getSlot(first));
        join(second);
        Assertions.assertEquals(1, party.getSlot(second));
        Assertions.assertFalse(party.hasFreeSlot());
    }

    @Test
    @DisplayName("In a room of twenty-four newcomers fill every slot before a leaver's comes up again")
    void testLargeRoom() {
        Session owner = openWide();
        PartyController.create(owner, "large", FAMILY, 1, 24);
        party = owner.getParty();

        Session leaver = openWide();
        join(leaver);

        for (int i = 2; i < 12; i++) join(openWide());

        party.setState(MatchState.STARTED, true);
        MembershipController.leave(leaver);

        for (int slot = 12; slot < 24; slot++) {
            Session late = openWide();

            join(late);
            Assertions.assertEquals(slot, party.getSlot(late));
        }

        Session last = openWide(), refused = openWide();
        join(last);
        Assertions.assertEquals(1, party.getSlot(last));

        MembershipController.join(refused, party.getCode(), FAMILY, 1);
        Assertions.assertNull(refused.getParty());
    }

    /**
     * @return A session whose game joins late and shows rooms of twenty-four.
     */

    private Session openWide() {
        Session session = open(LATE);

        session.getClient().describe(1, "", DiscRegion.PAL, 24);

        return session;
    }

    @Test
    @DisplayName("A quick match picks a waiting room before a running match")
    void testQuickMatch() {
        party.setState(MatchState.STARTED, true);
        Session quick = open(LATE), other = open(LATE), waiting = open(LATE);

        // Only the running match is there.
        ReservationController.request(quick, FAMILY, 1, "", 0, "");
        Assertions.assertEquals(1, ReservationController.getReserved(party, other, Clock.now()));

        // The newer room waits, so it comes first.
        PartyController.create(waiting, "game", FAMILY, 1, 3);
        ReservationController.request(other, FAMILY, 1, "", 0, "");
        Assertions.assertEquals(1, ReservationController.getReserved(waiting.getParty(), host, Clock.now()));
    }

    @Test
    @DisplayName("The newcomer asks the host, and only the host answers")
    void testWorld() {
        Session late = open(LATE);
        join(late);
        byte[] request = ByteBuffer.allocate(5).put((byte) RelayKind.WORLD_REQUEST.ordinal()).array();
        byte[] world = ByteBuffer.allocate(20).put((byte) RelayKind.WORLD.ordinal()).array();

        // Nobody has a running match to tell about yet.
        Assertions.assertFalse(party.getRelay().getRules().accept(late, host.getId(), request));

        party.setState(MatchState.STARTED, true);
        Assertions.assertTrue(party.getRelay().getRules().accept(late, host.getId(), request));
        Assertions.assertTrue(party.getRelay().getRules().accept(host, late.getId(), world));
        Assertions.assertFalse(party.getRelay().getRules().accept(late, host.getId(), world));
        Assertions.assertFalse(party.getRelay().getRules().accept(host, late.getId(), ByteBuffer.allocate(7).put((byte) RelayKind.WORLD.ordinal()).array()));
    }
}
