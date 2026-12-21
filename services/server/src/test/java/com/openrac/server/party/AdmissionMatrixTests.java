package com.openrac.server.party;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.PartyPacket;
import com.openrac.server.Session;
import com.openrac.server.chat.PlayerCard;
import com.openrac.utils.Clock;
import com.openrac.utils.logger.DebugLevel;
import com.openrac.utils.logger.Log;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Checks uniform room policy across all admission routes. */

@DisplayName("Admission Matrix")
class AdmissionMatrixTests {
    private static final String FAMILY = "rac3-60-1";
    private final String password = java.util.UUID.randomUUID().toString().substring(0, 24);
    private final String incorrect = java.util.UUID.randomUUID().toString().substring(0, 24);
    private final List<Session> users = new ArrayList<>();

    private Session user() {
        Session session = new Session(new EmbeddedChannel(), "user", true, false, true);
        session.setClient(1, "", DiscRegion.PAL, 8);
        session.enableChat(false);
        session.setExtensions(NetworkConstants.EXT_FILTERS);
        users.add(session);
        return session;
    }

    private static InputBuffer packet(Session session) {
        OutgoingPacket out = ((EmbeddedChannel) session.getChannel()).readOutbound();
        InputBuffer input = new InputBuffer(out.toByteArray());
        input.readUnsignedByte();
        return input;
    }

    @AfterEach
    void close() {
        for (Session member : users.reversed()) {
            PartyController.leave(member);
            PartyController.dropped(member, Clock.now());
            ((EmbeddedChannel)member.getChannel()).finishAndReleaseAll();
        }
    }

    @Test
    @DisplayName("Only the host can remove another held seat and prevent its resume")
    void testHostRemovesAwaySeat() {
        Session host = user(), peer = user(), other = user();
        PartyController.create(host, "", FAMILY, 1, 4);
        Party party = host.getParty();
        PartyController.join(peer, party.getCode(), FAMILY, 1);
        PartyController.join(other, party.getCode(), FAMILY, 1);
        PartyController.dropped(peer, Clock.now());
        Assertions.assertEquals(PartyController.KickReason.HOST_AWAY, party.kickReason(host, peer));
        PartyController.kick(other, peer.getId());
        Assertions.assertSame(party, peer.getParty());
        DebugLevel previous = Log.getLevel();
        PrintStream console = System.out;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PrintStream capture = new PrintStream(bytes)) {
            Log.setLevel(DebugLevel.VERBOSE);
            System.setOut(capture);
            PartyController.kick(host, peer.getId());
        } finally {
            System.setOut(console);
            Log.setLevel(previous);
        }
        Assertions.assertTrue(bytes.toString().contains("INFO"));
        Assertions.assertTrue(bytes.toString().contains("reason=HOST_AWAY"));
        Assertions.assertNull(peer.getParty());
        Assertions.assertTrue(party.wasKicked(peer));
        Assertions.assertNull(PartyController.resume(user(), party.getCode(), peer.getId(), peer.getResumeToken()));
    }

    @Test
    @DisplayName("Passwords share nat budget and expire")
    void testPasswordsShareNatBudgetAndExpire() {
        Passwords lock = new Passwords(password);
        for (int i = 0; i < 20; i++) {
            String key = "k" + (i / 5);
            Assertions.assertEquals(Opcodes.Error.ROOM_PASSWORD, lock.check(key, "ip", incorrect, i));
            if (i == 4) {
                Assertions.assertEquals(Opcodes.Error.TRY_LATER, lock.check(key, "other", password, i));
                Assertions.assertNull(lock.check("friend", "ip", password, i));
            }
        }
        Assertions.assertEquals(Opcodes.Error.TRY_LATER, lock.check("friend", "ip", password, 20));
        Assertions.assertNull(lock.check("k0", "ip", password, 600_020));
    }

    @Test
    @DisplayName("Locked listing and find")
    void testLockedListingAndFind() {
        Session host = user(), viewer = user();
        PartyController.create2(host, "private", FAMILY, 1, 2, PartyPolicy.OPEN.lock(password));
        Party party = host.getParty();
        Assertions.assertNotNull(party.check(viewer));
        PartyController.request(viewer, FAMILY, 1, "", 0, "");
        Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND.ordinal(), packet(viewer).readUnsignedByte());
        InputBuffer row = new InputBuffer(ListingV2.row(party, viewer, 2, Clock.now()).toByteArray());
        Assertions.assertEquals(party.getCode(), row.readString());
        row.readString();
        Assertions.assertEquals(1, row.readUnsignedByte());
        Assertions.assertEquals(2, row.readUnsignedByte());
        Assertions.assertEquals("private", row.readString());
        Assertions.assertEquals(0, row.readUnsignedShort());
        Assertions.assertEquals(party.revision, row.readInt());
        Assertions.assertEquals(NetworkConstants.LIST_LOCKED | NetworkConstants.LIST_FULL, row.readUnsignedByte());
        Assertions.assertEquals(10, row.size());
        Session plain = user();
        PartyController.request(plain, FAMILY, 1, party.getCode(), party.revision, password);
        Assertions.assertEquals(Opcodes.Error.SECURE_ONLY.ordinal(), packet(plain).readUnsignedByte());
    }

    @Test
    @DisplayName("Split reservations expire and recheck phase")
    void testSplitReservationsExpireAndRecheckPhase() {
        Session host = user(), viewer = user(), late = user();
        PartyController.create2(host, "", FAMILY, 1, 3, PartyPolicy.OPEN);
        Party party = host.getParty();
        PartyController.request(viewer, FAMILY, 2, party.getCode(), party.revision, "");
        InputBuffer held = packet(viewer);
        Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), held.readUnsignedByte());
        Assertions.assertNotNull(party.check(late));
        long expiry = Clock.now() + 20_000;
        Assertions.assertEquals(0, PartyController.reserved(party, late, expiry));
        PartyController.confirm(viewer, held.readLong(), expiry);
        Assertions.assertNull(viewer.getParty());
        Assertions.assertNull(party.check(late));
        PartyController.request(late, FAMILY, 1, "", 0, "");
        held = packet(late);
        held.readUnsignedByte();
        party.setState(MatchState.STARTED, true);
        PartyController.confirm(late, held.readLong(), Clock.now());
        Assertions.assertNull(late.getParty());
        Assertions.assertNotNull(party.check(late));
    }

    @Test
    @DisplayName("Direct invite find and resume respect blocks and cards")
    void testDirectInviteFindAndResumeRespectBlocksAndCards() {
        Session host = user();
        String key = "a".repeat(64);
        host.identify("host", "b".repeat(64), "device", 1);
        PartyController.create2(host, "", FAMILY, 1, 8, new PartyPolicy(0, 31, 63, Set.of(key), Set.of(), null));
        Party party = host.getParty();
        for (int route = 0; route < 3; route++) {
            Session target = user();
            target.identify("blocked", key, "", 2);
            PartyPacket body = new PartyPacket(Opcodes.Party.JOIN2);
            body.writeUnsignedByte(1);
            body.writeString(FAMILY);
            body.writeUnsignedByte(1);
            body.writeUnsignedByte(route);
            body.writeString(route == 1 ? "" : party.getCode());
            body.writeInt(0);
            body.writeString("");
            InputBuffer in = new InputBuffer(body.toByteArray());
            in.readUnsignedShort();
            AdmissionPolicy.receive(target, Opcodes.Party.JOIN2, in);
            Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND.ordinal(), packet(target).readUnsignedByte());
            Assertions.assertNotNull(AdmissionPolicy.check(party, target, 1, true, true));
        }
        Session other = user();
        party.policy = new PartyPolicy(0, 1, 1, Set.of(), Set.of(), null);
        other.setCard(new PlayerCard(0, "", 0, "1", "1", false, "none", false));
        Assertions.assertNull(party.check(other));
        other.setCard(new PlayerCard(0, "", 1, "1", "1", false, "none", false));
        Assertions.assertNotNull(party.check(other));
        Assertions.assertNotNull(AdmissionPolicy.check(party, other, 1, true, true));
        party.policy = PartyPolicy.OPEN;
        party.markKicked(other);
        Assertions.assertNotNull(party.check(other));
        other.setClient(1, "", DiscRegion.PAL, 4);
        Assertions.assertNotNull(AdmissionPolicy.check(party, other, 1, true, true));
    }

    @Test
    @DisplayName("Actual reservation confirms one seat revalidates card and rejects stale listings")
    void testActualReservationConfirmsOneSeatRevalidatesCardAndRejectsStaleListings() {
        Session host = user(), invitee = user(), other = user();
        PlayerCard pad = new PlayerCard(0, "", 0, "1", "1", false, "none", false);
        host.setCard(pad);
        invitee.setCard(pad);
        PartyController.create2(host, "pad", FAMILY, 1, 2, new PartyPolicy(0, 1, 1, Set.of(), Set.of(), null));
        Party party = host.getParty();
        PartyController.request(invitee, FAMILY, 1, party.getCode(), party.revision, "");
        InputBuffer reservation = packet(invitee);
        Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), reservation.readUnsignedByte());
        invitee.setCard(new PlayerCard(0, "", 1, "1", "1", false, "none", false));
        PartyController.confirm(invitee, reservation.readLong(), Clock.now());
        Assertions.assertEquals(Opcodes.Error.FILTERED.ordinal(), packet(invitee).readUnsignedByte());
        Assertions.assertNull(invitee.getParty());
        PartyController.request(other, FAMILY, 1, party.getCode(), party.revision + 1, "");
        Assertions.assertEquals(Opcodes.Error.POLICY_CHANGED.ordinal(), packet(other).readUnsignedByte());
        Session direct = user();
        direct.setCard(pad);
        PartyController.request(direct, FAMILY, 1, party.getCode(), 0, "");
        reservation = packet(direct);
        Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), reservation.readUnsignedByte());
        PartyController.confirm(direct, reservation.readLong(), Clock.now());
        Assertions.assertSame(party, direct.getParty());
        Assertions.assertEquals(2, party.getPlayers());
        Assertions.assertNotNull(party.check(other));
    }

    @Test
    @DisplayName("Hidden allow list and verified creator resume")
    void testHiddenAllowListAndVerifiedCreatorResume() {
        String ownerKey = "a".repeat(64), accepted = "b".repeat(64);
        Session creator = user(), viewer = user(), stranger = user();
        creator.identify("host", ownerKey, "device", 1);
        viewer.identify("member", accepted, "", 2);
        PartyController.create2(creator, "", FAMILY, 1, 4,
                new PartyPolicy(NetworkConstants.LIST_HIDDEN, 31, 63, Set.of(), Set.of(accepted), null));
        Party party = creator.getParty();
        Assertions.assertNotNull(party.check(stranger));
        Assertions.assertNull(party.check(viewer));
        PartyController.request(viewer, FAMILY, 1, "", 0, "");
        Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND.ordinal(), packet(viewer).readUnsignedByte());
        ListingV2.send(viewer, FAMILY, 1);
        InputBuffer list = packet(viewer);
        Assertions.assertEquals(Opcodes.Party.LIST2.ordinal(), list.readUnsignedByte());
        Assertions.assertEquals(1, list.readUnsignedByte());
        Assertions.assertEquals(0, list.readUnsignedByte());

        PartyController.dropped(creator, Clock.now());
        long token = creator.getResumeToken();
        Assertions.assertNull(PartyController.resume(stranger, party.getCode(), creator.getId(), token));
        Session fresh = user();
        fresh.identify("host", ownerKey, "device", 1);
        EmbeddedChannel original = (EmbeddedChannel)creator.getChannel();
        try {
            Assertions.assertNull(PartyController.resume(fresh, party.getCode(), creator.getId(), token + 1));
            Assertions.assertSame(creator, PartyController.resume(fresh, party.getCode(), creator.getId(), token));
            Assertions.assertSame(creator, party.getHost());
        } finally {
            com.openrac.server.SessionRegistry.remove(creator);
            original.finishAndReleaseAll();
        }
    }

    @Test
    @DisplayName("Away room expires after two minutes and plaintext submission fails closed")
    void testAwayRoomExpiresAfterTwoMinutesAndPlaintextSubmissionFailsClosed() {
        Session host = user();
        PartyController.create2(host, "", FAMILY, 1, 4, PartyPolicy.OPEN);
        String code = host.getParty().getCode();
        long now = Clock.now();
        PartyController.dropped(host, now);
        PartyController.sweep(now + 119_999);
        Assertions.assertTrue(PartyController.exists(code));
        PartyController.sweep(now + 120_000);
        Assertions.assertFalse(PartyController.exists(code));

        Session plain = user();
        OutputBuffer in = new OutputBuffer();
        in.writeUnsignedByte(NetworkConstants.POLICY_VERSION);
        in.writeString("password");
        AdmissionPolicy.receive(plain, Opcodes.Party.CHANNEL2, new InputBuffer(in.toByteArray()));
        InputBuffer response = packet(plain);
        Assertions.assertEquals(Opcodes.Party.CHANNEL2.ordinal(), response.readUnsignedByte());
        Assertions.assertEquals(Opcodes.Error.SECURE_ONLY.ordinal() + 1, response.readUnsignedByte());
        Assertions.assertFalse(plain.unlocked);
    }

    @Test
    @DisplayName("Cancelling releases both seats and old tokens cannot cancel new holds")
    void testCancellingReleasesBothSeatsAndOldTokensCannotCancelNewHolds() {
        Session host = user(), viewer = user(), late = user();
        PartyController.create2(host, "", FAMILY, 1, 3, PartyPolicy.OPEN);
        Party party = host.getParty();
        PartyController.request(viewer, FAMILY, 2, party.getCode(), 0, "");
        InputBuffer notice = packet(viewer);
        Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), notice.readUnsignedByte());
        long token = notice.readLong();
        PartyController.confirm(viewer, token ^ 1, Clock.now());
        Assertions.assertEquals(Opcodes.Error.RESERVATION_EXPIRED.ordinal(), packet(viewer).readUnsignedByte());
        Assertions.assertNotNull(party.check(late));
        Assertions.assertTrue(PartyController.leave(viewer));
        Assertions.assertNull(party.check(late));
        PartyController.confirm(viewer, token, Clock.now());
        Assertions.assertNull(viewer.getParty());
        Assertions.assertEquals(1, party.getPlayers());
    }

    @Test
    @DisplayName("Leave cancels pending private create before publication")
    void testLeaveCancelsPendingPrivateCreateBeforePublication() {
        Session host = user();
        synchronized (PartyController.class) {
            // Even a fast worker cannot finish publishing until this command sequence completes.
            PartyController.createLocked(host, "private", FAMILY, 1, 4, PartyPolicy.OPEN, password);
            Assertions.assertTrue(PartyController.leave(host));
            Assertions.assertFalse(PartyController.leave(host));
            Assertions.assertNull(host.getParty());
        }
    }

    @Test
    @DisplayName("Legacy codes cannot bypass policy and new clients can join legacy rooms")
    void testLegacyCodesCannotBypassPolicyAndNewClientsCanJoinLegacyRooms() {
        Session host = user(), legacy = user(), viewer = user();
        legacy.setExtensions(0);
        PartyController.create2(host, "", FAMILY, 1, 4, PartyPolicy.OPEN.lock(password));
        Party party = host.getParty();
        PartyController.join(legacy, party.getCode(), FAMILY, 1);
        Assertions.assertNull(legacy.getParty());
        Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND.ordinal(), packet(legacy).readUnsignedByte());
        PartyController.create(legacy, "", FAMILY, 1, 4);
        PartyController.request(viewer, FAMILY, 1, "", 0, "");
        InputBuffer notice = packet(viewer);
        Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), notice.readUnsignedByte());
        PartyController.confirm(viewer, notice.readLong(), Clock.now());
        Assertions.assertSame(legacy.getParty(), viewer.getParty());
    }

    @Test
    @DisplayName("Nonce is single use")
    void testNonceIsSingleUse() {
        Latency latency = new Latency();
        long nonce = latency.challenge(50);
        latency.echo(nonce + 1, 51);
        Assertions.assertEquals(-1, latency.sample(51));
        latency.echo(nonce, 77);
        latency.echo(nonce, 99);
        Assertions.assertEquals(27, latency.sample(100));
        Assertions.assertEquals(-1, latency.sample(16_000));
    }
}
