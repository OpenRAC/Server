package com.openrac.server.controllers;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.SessionTestCase;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.AdmissionStage;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.party.PartyPolicy;
import com.openrac.server.game.session.Session;

import java.util.Set;
import java.util.UUID;

/**
 * Checks how a seat is held, confirmed and given up, and who a party's policy refuses one.
 */

@DisplayName("Reservation Controller Tests")
class ReservationControllerTests extends SessionTestCase {
    private final String password = UUID.randomUUID().toString().substring(0, 24);

    @Nested
    @DisplayName("Seat Tests")
    class SeatTests {
        @Test
        @DisplayName("Split reservations expire and recheck phase")
        void testSplit() {
            Session host = open(), viewer = open(), late = open();
            ReservationController.open(host, "", FAMILY, 1, 3, PartyPolicy.open);
            Party party = host.getParty();
            ReservationController.request(viewer, FAMILY, 2, party.getCode(), party.getSettings().getRevision(), "");
            InputBuffer held = read(viewer);
            Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), held.readUnsignedByte());
            Assertions.assertNotNull(AdmissionRules.check(party, late, late.getPlayers(), AdmissionStage.ASKING));
            long expiry = Clock.now() + 20_000;
            Assertions.assertEquals(0, ReservationController.getReserved(party, late, expiry));
            ReservationController.confirm(viewer, held.readLong(), expiry);
            Assertions.assertNull(viewer.getParty());
            Assertions.assertNull(AdmissionRules.check(party, late, late.getPlayers(), AdmissionStage.ASKING));
            ReservationController.request(late, FAMILY, 1, "", 0, "");
            held = read(late);
            held.readUnsignedByte();
            party.setState(MatchState.STARTED, true);
            ReservationController.confirm(late, held.readLong(), Clock.now());
            Assertions.assertNull(late.getParty());
            Assertions.assertNotNull(AdmissionRules.check(party, late, late.getPlayers(), AdmissionStage.ASKING));
        }

        @Test
        @DisplayName("Actual reservation confirms one seat revalidates card and rejects stale listings")
        void testConfirm() {
            Session host = open(), invitee = open(), other = open();
            PlayerCard pad = new PlayerCard(0, "", 0, "1", "1", false, "none", false);
            host.setCard(pad);
            invitee.setCard(pad);
            ReservationController.open(host, "pad", FAMILY, 1, 2, new PartyPolicy(0, 1, 1, Set.of(), Set.of(), null));
            Party party = host.getParty();
            ReservationController.request(invitee, FAMILY, 1, party.getCode(), party.getSettings().getRevision(), "");
            InputBuffer reservation = read(invitee);
            Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), reservation.readUnsignedByte());
            invitee.setCard(new PlayerCard(0, "", 1, "1", "1", false, "none", false));
            ReservationController.confirm(invitee, reservation.readLong(), Clock.now());
            Assertions.assertEquals(Opcodes.Error.FILTERED.ordinal(), read(invitee).readUnsignedByte());
            Assertions.assertNull(invitee.getParty());
            ReservationController.request(other, FAMILY, 1, party.getCode(), party.getSettings().getRevision() + 1, "");
            Assertions.assertEquals(Opcodes.Error.POLICY_CHANGED.ordinal(), read(other).readUnsignedByte());
            Session direct = open();
            direct.setCard(pad);
            ReservationController.request(direct, FAMILY, 1, party.getCode(), 0, "");
            reservation = read(direct);
            Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), reservation.readUnsignedByte());
            ReservationController.confirm(direct, reservation.readLong(), Clock.now());
            Assertions.assertSame(party, direct.getParty());
            Assertions.assertEquals(2, party.getPlayers());
            Assertions.assertNotNull(AdmissionRules.check(party, other, other.getPlayers(), AdmissionStage.ASKING));
        }

        @Test
        @DisplayName("Cancelling releases both seats and old tokens cannot cancel new holds")
        void testCancel() {
            Session host = open(), viewer = open(), late = open();
            ReservationController.open(host, "", FAMILY, 1, 3, PartyPolicy.open);
            Party party = host.getParty();
            ReservationController.request(viewer, FAMILY, 2, party.getCode(), 0, "");
            InputBuffer notice = read(viewer);
            Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), notice.readUnsignedByte());
            long token = notice.readLong();
            ReservationController.confirm(viewer, token ^ 1, Clock.now());
            Assertions.assertEquals(Opcodes.Error.RESERVATION_EXPIRED.ordinal(), read(viewer).readUnsignedByte());
            Assertions.assertNotNull(AdmissionRules.check(party, late, late.getPlayers(), AdmissionStage.ASKING));
            Assertions.assertTrue(MembershipController.leave(viewer));
            Assertions.assertNull(AdmissionRules.check(party, late, late.getPlayers(), AdmissionStage.ASKING));
            ReservationController.confirm(viewer, token, Clock.now());
            Assertions.assertNull(viewer.getParty());
            Assertions.assertEquals(1, party.getPlayers());
        }

        @Test
        @DisplayName("Leave cancels pending private create before publication")
        void testCancelCreate() {
            Session host = open();
            synchronized (PartyController.class) {
                // Even a fast worker cannot finish publishing until this command sequence completes.
                ReservationController.openLocked(host, "private", FAMILY, 1, 4, PartyPolicy.open, password);
                Assertions.assertTrue(MembershipController.leave(host));
                Assertions.assertFalse(MembershipController.leave(host));
                Assertions.assertNull(host.getParty());
            }
        }
    }

    @Nested
    @DisplayName("Policy Tests")
    class PolicyTests {
        @Test
        @DisplayName("Direct invite find and resume respect blocks and cards")
        void testBlocksAndCards() {
            Session host = open();
            String key = "a".repeat(64);
            host.identify("host", "b".repeat(64), "device", 1);
            ReservationController.open(host, "", FAMILY, 1, 8, new PartyPolicy(0, 31, 63, Set.of(key), Set.of(), null));
            Party party = host.getParty();
            for (int route = 0; route < 3; route++) {
                Session target = open();
                target.identify("blocked", key, "", 2);
                PartyPacket body = new PartyPacket(Opcodes.Party.JOIN2);
                body.writeUnsignedByte(1);
                body.writeString(FAMILY);
                body.writeUnsignedByte(1);
                body.writeUnsignedByte(route);
                body.writeString(route == 1 ? "" : party.getCode());
                body.writeInt(0);
                body.writeString("");
                send(target, body);
                Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND.ordinal(), read(target).readUnsignedByte());
                Assertions.assertNotNull(AdmissionRules.check(party, target, 1, AdmissionStage.RESUMING));
            }
            Session other = open();
            party.getSettings().apply(new PartyPolicy(0, 1, 1, Set.of(), Set.of(), null), party.getSettings().isExtended());
            other.setCard(new PlayerCard(0, "", 0, "1", "1", false, "none", false));
            Assertions.assertNull(AdmissionRules.check(party, other, other.getPlayers(), AdmissionStage.ASKING));
            other.setCard(new PlayerCard(0, "", 1, "1", "1", false, "none", false));
            Assertions.assertNotNull(AdmissionRules.check(party, other, other.getPlayers(), AdmissionStage.ASKING));
            Assertions.assertNotNull(AdmissionRules.check(party, other, 1, AdmissionStage.RESUMING));
            party.getSettings().apply(PartyPolicy.open, party.getSettings().isExtended());
            party.getSanctions().noteKick(other);
            Assertions.assertNotNull(AdmissionRules.check(party, other, other.getPlayers(), AdmissionStage.ASKING));
            other.getClient().describe(1, "", DiscRegion.PAL, 4);
            Assertions.assertNotNull(AdmissionRules.check(party, other, 1, AdmissionStage.RESUMING));
        }

        @Test
        @DisplayName("Hidden allow list and verified creator resume")
        void testAllowList() {
            String ownerKey = "a".repeat(64), accepted = "b".repeat(64);
            Session creator = open(), viewer = open(), stranger = open();
            creator.identify("host", ownerKey, "device", 1);
            viewer.identify("member", accepted, "", 2);
            ReservationController.open(creator, "", FAMILY, 1, 4,
                    new PartyPolicy(RoomConstants.LIST_HIDDEN, 31, 63, Set.of(), Set.of(accepted), null));
            Party party = creator.getParty();
            Assertions.assertNotNull(AdmissionRules.check(party, stranger, stranger.getPlayers(), AdmissionStage.ASKING));
            Assertions.assertNull(AdmissionRules.check(party, viewer, viewer.getPlayers(), AdmissionStage.ASKING));
            ReservationController.request(viewer, FAMILY, 1, "", 0, "");
            Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND.ordinal(), read(viewer).readUnsignedByte());
            ListingController.sendVersioned(viewer, FAMILY, 1);
            InputBuffer list = read(viewer);
            Assertions.assertEquals(Opcodes.Party.LIST2.ordinal(), list.readUnsignedByte());
            Assertions.assertEquals(1, list.readUnsignedByte());
            Assertions.assertEquals(0, list.readUnsignedByte());

            ResumeController.suspend(creator, Clock.now());
            long token = creator.getPresence().getResumeToken();
            Assertions.assertNull(ResumeController.resume(stranger, party.getCode(), creator.getId(), token, -1));
            Session fresh = open();
            fresh.identify("host", ownerKey, "device", 1);
            EmbeddedChannel original = (EmbeddedChannel) creator.getChannel();
            try {
                Assertions.assertNull(ResumeController.resume(fresh, party.getCode(), creator.getId(), token + 1, -1));
                Assertions.assertSame(creator, ResumeController.resume(fresh, party.getCode(), creator.getId(), token, -1));
                Assertions.assertSame(creator, party.getHost());
            } finally {
                SessionController.remove(creator);
                original.finishAndReleaseAll();
            }
        }

        @Test
        @DisplayName("Legacy codes cannot bypass policy and new clients can join legacy rooms")
        void testLegacyClients() {
            Session host = open(), legacy = open(), viewer = open();
            legacy.getClient().setExtensions(0);
            ReservationController.open(host, "", FAMILY, 1, 4, PartyPolicy.open.lock(password));
            Party party = host.getParty();
            MembershipController.join(legacy, party.getCode(), FAMILY, 1);
            Assertions.assertNull(legacy.getParty());
            Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND.ordinal(), read(legacy).readUnsignedByte());
            PartyController.create(legacy, "", FAMILY, 1, 4);
            ReservationController.request(viewer, FAMILY, 1, "", 0, "");
            InputBuffer notice = read(viewer);
            Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), notice.readUnsignedByte());
            ReservationController.confirm(viewer, notice.readLong(), Clock.now());
            Assertions.assertSame(legacy.getParty(), viewer.getParty());
        }
    }
}
