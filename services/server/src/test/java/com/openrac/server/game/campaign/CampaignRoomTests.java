package com.openrac.server.game.campaign;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.net.packets.values.Denial;
import com.openrac.common.system.constants.CampaignConstants;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.PartyRequests;
import com.openrac.server.SessionTestCase;
import com.openrac.server.controllers.HostController;
import com.openrac.server.controllers.MembershipController;
import com.openrac.server.controllers.ReservationController;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.AdmissionStage;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.party.PartyListing;
import com.openrac.server.game.party.PartyPolicy;
import com.openrac.server.game.party.PartySerializer;
import com.openrac.server.game.session.Session;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.Set;

/**
 * Opens, lists and enters rooms that play Deadlocked's campaign.
 */

@DisplayName("Campaign Rooms")
class CampaignRoomTests extends SessionTestCase {
    private static final String BUILD = "1.4.0 abcdef0";

    /**
     * @param region The disc it plays.
     * @param build The build of its game.
     * @return A player of Deadlocked who can play the campaign with others.
     */

    private Session open(DiscRegion region, String build) {
        Session session = open();

        session.getClient().play("rac4-online-1");
        session.getClient().describe(1, build, region, 24);
        session.getClient().setExtensions(CapabilityConstants.EXT_FILTERS | CapabilityConstants.EXT_CAMPAIGN);

        return session;
    }

    /**
     * @return A player of the PAL disc.
     */

    private Session openPlayer() {
        return open(DiscRegion.PAL, BUILD);
    }

    /**
     * @param size The players it is for.
     * @param players The players of the host's console.
     * @return A CREATE2 of a campaign anybody may join.
     */

    private static PartyPacket create(int size, int players) {
        PartyPacket packet = new PartyPacket(Opcodes.Party.CREATE2);

        packet.writeUnsignedByte(1);
        packet.writeString(CampaignConstants.FAMILY);
        packet.writeUnsignedByte(players);
        packet.writeUnsignedByte(size);
        packet.writeString("Catacrom");
        packet.writeUnsignedByte(0);
        packet.writeUnsignedByte(RoomConstants.PLATFORM_MASK);
        packet.writeUnsignedByte(RoomConstants.INPUT_MASK);
        packet.writeUnsignedByte(0);
        packet.writeUnsignedByte(0);
        packet.writeString("");

        return packet;
    }

    /**
     * @param size The players it is for.
     * @return A party its host opened with that packet.
     */

    private Party openParty(int size) {
        Session host = openPlayer();

        send(host, create(size, 1));

        return host.getParty();
    }

    /**
     * Reserves a seat and takes it.
     * @param party The party.
     * @param session Who joins it.
     */

    private static void enter(Party party, Session session) {
        ReservationController.request(session, CampaignConstants.FAMILY, 1, party.getCode(), 0, "");

        InputBuffer reply = read(session);

        Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), reply.readUnsignedByte());
        ReservationController.confirm(session, reply.readLong(), Clock.now());
        Assertions.assertSame(party, session.getParty());
    }

    /**
     * @param party The party.
     * @param viewer Who asks.
     * @return What keeps the viewer out, or null.
     */

    private static Opcodes.Error getRefusal(Party party, Session viewer) {
        // The packet's own bytes are what the client reads.
        ErrorPacket refusal = AdmissionRules.check(party, viewer, 1, AdmissionStage.ASKING);

        return refusal == null ? null : Opcodes.Error.get(refusal.toByteArray()[1]);
    }

    @Nested
    @DisplayName("Entry Tests")
    class EntryTests {
        @Test
        @DisplayName("Four players at most share a campaign, and nobody opens one alone")
        void testSizes() {
            Party party = openParty(24);

            Assertions.assertEquals(4, party.getSize());

            for (int i = 0; i < 3; i++) enter(party, openPlayer());

            Assertions.assertEquals(Opcodes.Error.PARTY_FULL, getRefusal(party, openPlayer()));
            Assertions.assertEquals(2, openParty(2).getSize());
            Assertions.assertThrows(BufferUnderflowException.class, () -> openParty(1));

            // Two on one console would need a second view.
            Assertions.assertThrows(BufferUnderflowException.class, () -> send(openPlayer(), create(4, 2)));
        }

        @Test
        @DisplayName("Only the same build on the same disc gets in, and the list says why")
        void testDifferences() {
            Party party = openParty(4);

            check(party, open(DiscRegion.PAL, BUILD), null, Denial.NONE);
            check(party, open(DiscRegion.NTSC_U, BUILD), "disc", Denial.DISC);
            check(party, open(DiscRegion.PAL, "1.3.9"), "build", Denial.BUILD);

            Session older = openPlayer();

            older.getClient().setExtensions(CapabilityConstants.EXT_FILTERS);
            check(party, older, "protocol", Denial.PROTOCOL);
            Assertions.assertThrows(BufferUnderflowException.class, () -> send(older, create(4, 1)));
        }

        /**
         * @param party The party.
         * @param viewer Who asks for a seat and for its row.
         * @param reason The text of the refusal, or null for none.
         * @param denial What the row says.
         */

        private void check(Party party, Session viewer, String reason, Denial denial) {
            ErrorPacket refusal = AdmissionRules.check(party, viewer, 1, AdmissionStage.ASKING);

            // Who fits in is told nothing.
            if (reason == null) Assertions.assertNull(refusal);
            else {
                InputBuffer body = new InputBuffer(refusal.toByteArray());

                body.readUnsignedByte();
                Assertions.assertEquals(Opcodes.Error.INCOMPATIBLE.ordinal(), body.readUnsignedByte());
                Assertions.assertEquals(reason, body.readString());
            }

            viewer.getClient().setExtensions(viewer.getClient().getExtensions() | CapabilityConstants.EXT_ADMIN);

            byte[] row = PartyListing.serialize(party, viewer, 1, Clock.now()).toByteArray();

            Assertions.assertEquals(denial.ordinal(), row[row.length - 1]);
        }

        @Test
        @DisplayName("Clients that know the campaign are told the kind of room, others get the bytes they know")
        void testKind() {
            Session host = openPlayer();
            Session older = openPlayer();
            Party campaign = new Party("COOP", host, "", CampaignConstants.FAMILY, 4);
            Party match = new Party("ARENA", host, "", "rac4-60-1", 10);

            older.getClient().setExtensions(CapabilityConstants.EXT_FILTERS);

            byte[] known = ByteBuffer.allocate(7).put((byte) 1).putInt(host.getId()).put((byte) 0).put((byte) 4).array();

            Assertions.assertArrayEquals(known, PartySerializer.serializeSlots(campaign, older).toByteArray());
            Assertions.assertArrayEquals(ByteBuffer.allocate(8).put(known).put((byte) 1).array(), PartySerializer.serializeSlots(campaign, host).toByteArray());

            known[6] = 10;
            Assertions.assertArrayEquals(known, PartySerializer.serializeSlots(match, older).toByteArray());
            Assertions.assertArrayEquals(ByteBuffer.allocate(8).put(known).put((byte) 0).array(), PartySerializer.serializeSlots(match, host).toByteArray());
        }

        @Test
        @DisplayName("Friends only and hidden rooms work as everywhere")
        void testPolicies() {
            Session host = openPlayer();
            Session friend = openPlayer();
            String key = "b".repeat(64);

            host.identify("host", "c".repeat(64), "campaign", 1);
            friend.identify("friend", key, "", 2);
            ReservationController.open(host, "", CampaignConstants.FAMILY, 1, 4,
                    new PartyPolicy(RoomConstants.LIST_HIDDEN, RoomConstants.PLATFORM_MASK, RoomConstants.INPUT_MASK, Set.of(), Set.of(key), null));

            Assertions.assertNull(getRefusal(host.getParty(), friend));
            Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND, getRefusal(host.getParty(), openPlayer()));
        }

        @Test
        @DisplayName("The requests from before policies do not know these rooms")
        void testOlderRequests() {
            Session session = openPlayer();

            session.getClient().setExtensions(CapabilityConstants.EXT_CAMPAIGN);

            for (PartyPacket request : new PartyPacket[] {PartyRequests.create("", CampaignConstants.FAMILY, 1, 4), PartyRequests.find(CampaignConstants.FAMILY)}) {
                send(session, request);
                Assertions.assertEquals(Opcodes.Error.OTHER_GAME.ordinal(), read(session).readUnsignedByte());
            }

            Assertions.assertNull(session.getParty());
        }

        @Test
        @DisplayName("An advert names a level of the campaign, or nobody gets in")
        void testAdverts() {
            Party party = openParty(4);

            for (byte[] broken : new byte[][] {{1, 21, 0, 0}, {2, 21, 0, 0, 0}, {1, 20, 0, 0, 0}, {1, 36, 0, 0, 0}, {1, 21, 5, 0, 0}, {1, 21, -1, 0, 0}}) {
                party.getSettings().setAdvert(broken);
                Assertions.assertEquals(0, party.getSettings().getAdmissionSize());
            }

            party.getSettings().setAdvert(new byte[] {1, 35, 4, 1, 3});
            Assertions.assertEquals(4, party.getSettings().getAdmissionSize());
        }
    }

    @Nested
    @DisplayName("Running Tests")
    class RunningTests {
        @Test
        @DisplayName("Players come and go while the campaign runs, and the next one hosts")
        void testLateEntry() {
            Party party = openParty(2);
            Session host = party.getHost();
            Session partner = openPlayer();
            Session late = openPlayer();

            enter(party, partner);
            HostController.setState(host, MatchState.STARTED, false);
            Assertions.assertEquals(Opcodes.Error.PARTY_FULL, getRefusal(party, late));

            MembershipController.leave(host);
            Assertions.assertSame(partner, party.getHost());
            Assertions.assertEquals(MatchState.STARTED, party.getState());

            // The seat is free at once, not after the match.
            enter(party, late);
            Assertions.assertEquals(0, party.getSlot(late));

            // It is neither rated nor voted on.
            Assertions.assertNull(party.getMatch().getTracker());
            Assertions.assertNull(party.getMatch().getIntegrity());
        }

        @Test
        @DisplayName("Whoever was removed stays out")
        void testKick() {
            Party party = openParty(4);
            Session member = openPlayer();

            enter(party, member);
            MembershipController.kick(party.getHost(), member.getId());
            Assertions.assertNull(member.getParty());
            Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND, getRefusal(party, member));
        }
    }
}
