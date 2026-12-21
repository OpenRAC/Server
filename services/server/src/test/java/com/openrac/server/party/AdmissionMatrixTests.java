package com.openrac.server.party;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.PartyPacket;
import com.openrac.server.Session;
import com.openrac.server.chat.PlayerCard;
import com.openrac.utils.Clock;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class AdmissionMatrixTests {
    private static final String FAMILY = "rac3-60-1";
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
        var out = (com.openrac.net.packets.model.OutgoingPacket) ((EmbeddedChannel)session.getChannel()).readOutbound();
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
    void passwordsShareNatBudgetAndExpire() {
        Passwords lock = new Passwords("lombax");
        for (int i = 0; i < 20; i++) {
            String key = "k" + (i / 5);
            assertEquals(Opcodes.Error.ROOM_PASSWORD, lock.check(key, "ip", "wrong", i));
            if (i == 4) {
                assertEquals(Opcodes.Error.TRY_LATER, lock.check(key, "other", "lombax", i));
                assertNull(lock.check("friend", "ip", "lombax", i));
            }
        }
        assertEquals(Opcodes.Error.TRY_LATER, lock.check("friend", "ip", "lombax", 20));
        assertNull(lock.check("k0", "ip", "lombax", 600_020));
    }

    @Test
    void lockedListingAndFind() {
        Session host = user(), viewer = user();
        PartyController.create2(host, "private", FAMILY, 1, 2, PartyPolicy.OPEN.lock("key"));
        Party party = host.getParty();
        assertNotNull(party.check(viewer));
        PartyController.request(viewer, FAMILY, 1, "", 0, "");
        assertEquals(Opcodes.Error.PARTY_NOT_FOUND.ordinal(), packet(viewer).readUnsignedByte());
        InputBuffer row = new InputBuffer(ListingV2.row(party, viewer, 2, Clock.now()).toByteArray());
        assertEquals(party.getCode(), row.readString());
        row.readString();
        assertEquals(1, row.readUnsignedByte());
        assertEquals(2, row.readUnsignedByte());
        assertEquals("private", row.readString());
        assertEquals(0, row.readUnsignedShort());
        assertEquals(party.revision, row.readInt());
        assertEquals(NetworkConstants.LIST_LOCKED | NetworkConstants.LIST_FULL, row.readUnsignedByte());
        assertEquals(10, row.size());
        Session plain = user();
        PartyController.request(plain, FAMILY, 1, party.getCode(), party.revision, "key");
        assertEquals(Opcodes.Error.SECURE_ONLY.ordinal(), packet(plain).readUnsignedByte());
    }

    @Test
    void splitReservationsExpireAndRecheckPhase() {
        Session host = user(), viewer = user(), late = user();
        PartyController.create2(host, "", FAMILY, 1, 3, PartyPolicy.OPEN);
        Party party = host.getParty();
        PartyController.request(viewer, FAMILY, 2, party.getCode(), party.revision, "");
        InputBuffer held = packet(viewer);
        assertEquals(Opcodes.Party.RESERVED.ordinal(), held.readUnsignedByte());
        assertNotNull(party.check(late));
        long expiry = Clock.now() + 20_000;
        assertEquals(0, PartyController.reserved(party, late, expiry));
        PartyController.confirm(viewer, held.readLong(), expiry);
        assertNull(viewer.getParty());
        assertNull(party.check(late));
        PartyController.request(late, FAMILY, 1, "", 0, "");
        held = packet(late);
        held.readUnsignedByte();
        party.setState(MatchState.STARTED, true);
        PartyController.confirm(late, held.readLong(), Clock.now());
        assertNull(late.getParty());
        assertNotNull(party.check(late));
    }

    @Test
    void directInviteFindAndResumeRespectBlocksAndCards() {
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
            assertEquals(Opcodes.Error.PARTY_NOT_FOUND.ordinal(), packet(target).readUnsignedByte());
            assertNotNull(AdmissionPolicy.check(party, target, 1, true, true));
        }
        Session other = user();
        party.policy = new PartyPolicy(0, 1, 1, Set.of(), Set.of(), null);
        other.setCard(new PlayerCard(0, "", 0, "1", "1", false, "none", false));
        assertNull(party.check(other));
        other.setCard(new PlayerCard(0, "", 1, "1", "1", false, "none", false));
        assertNotNull(party.check(other));
        assertNotNull(AdmissionPolicy.check(party, other, 1, true, true));
        party.policy = PartyPolicy.OPEN;
        party.markKicked(other);
        assertNotNull(party.check(other));
        other.setClient(1, "", DiscRegion.PAL, 4);
        assertNotNull(AdmissionPolicy.check(party, other, 1, true, true));
    }

    @Test
    void actualReservationConfirmsOneSeatRevalidatesCardAndRejectsStaleListings() {
        Session host = user(), invitee = user(), other = user();
        var pad = new PlayerCard(0, "", 0, "1", "1", false, "none", false);
        host.setCard(pad);
        invitee.setCard(pad);
        PartyController.create2(host, "pad", FAMILY, 1, 2, new PartyPolicy(0, 1, 1, Set.of(), Set.of(), null));
        Party party = host.getParty();
        PartyController.request(invitee, FAMILY, 1, party.getCode(), party.revision, "");
        InputBuffer reservation = packet(invitee);
        assertEquals(Opcodes.Party.RESERVED.ordinal(), reservation.readUnsignedByte());
        invitee.setCard(new PlayerCard(0, "", 1, "1", "1", false, "none", false));
        PartyController.confirm(invitee, reservation.readLong(), Clock.now());
        assertEquals(Opcodes.Error.FILTERED.ordinal(), packet(invitee).readUnsignedByte());
        assertNull(invitee.getParty());
        PartyController.request(other, FAMILY, 1, party.getCode(), party.revision + 1, "");
        assertEquals(Opcodes.Error.POLICY_CHANGED.ordinal(), packet(other).readUnsignedByte());
        Session direct = user();
        direct.setCard(pad);
        PartyController.request(direct, FAMILY, 1, party.getCode(), 0, "");
        reservation = packet(direct);
        assertEquals(Opcodes.Party.RESERVED.ordinal(), reservation.readUnsignedByte());
        PartyController.confirm(direct, reservation.readLong(), Clock.now());
        assertSame(party, direct.getParty());
        assertEquals(2, party.getPlayers());
        assertNotNull(party.check(other));
    }

    @Test
    void hiddenAllowListAndVerifiedCreatorResume() {
        String ownerKey = "a".repeat(64), accepted = "b".repeat(64);
        Session creator = user(), viewer = user(), stranger = user();
        creator.identify("host", ownerKey, "device", 1);
        viewer.identify("member", accepted, "", 2);
        PartyController.create2(creator, "", FAMILY, 1, 4,
                new PartyPolicy(NetworkConstants.LIST_HIDDEN, 31, 63, Set.of(), Set.of(accepted), null));
        Party party = creator.getParty();
        assertNotNull(party.check(stranger));
        assertNull(party.check(viewer));
        PartyController.request(viewer, FAMILY, 1, "", 0, "");
        assertEquals(Opcodes.Error.PARTY_NOT_FOUND.ordinal(), packet(viewer).readUnsignedByte());
        ListingV2.send(viewer, FAMILY, 1);
        InputBuffer list = packet(viewer);
        assertEquals(Opcodes.Party.LIST2.ordinal(), list.readUnsignedByte());
        assertEquals(1, list.readUnsignedByte());
        assertEquals(0, list.readUnsignedByte());

        PartyController.dropped(creator, Clock.now());
        long token = creator.getResumeToken();
        assertNull(PartyController.resume(stranger, party.getCode(), creator.getId(), token));
        Session fresh = user();
        fresh.identify("host", ownerKey, "device", 1);
        var original = (EmbeddedChannel)creator.getChannel();
        try {
            assertNull(PartyController.resume(fresh, party.getCode(), creator.getId(), token + 1));
            assertSame(creator, PartyController.resume(fresh, party.getCode(), creator.getId(), token));
            assertSame(creator, party.getHost());
        } finally {
            com.openrac.server.SessionRegistry.remove(creator);
            original.finishAndReleaseAll();
        }
    }

    @Test
    void awayRoomExpiresAfterTwoMinutesAndPlaintextSubmissionFailsClosed() {
        Session host = user();
        PartyController.create2(host, "", FAMILY, 1, 4, PartyPolicy.OPEN);
        String code = host.getParty().getCode();
        long now = Clock.now();
        PartyController.dropped(host, now);
        PartyController.sweep(now + 119_999);
        assertTrue(PartyController.exists(code));
        PartyController.sweep(now + 120_000);
        assertFalse(PartyController.exists(code));

        var plain = user();
        var in = new com.openrac.net.packets.model.OutputBuffer();
        in.writeUnsignedByte(NetworkConstants.POLICY_VERSION);
        in.writeString("password");
        AdmissionPolicy.receive(plain, Opcodes.Party.CHANNEL2, new InputBuffer(in.toByteArray()));
        var response = packet(plain);
        assertEquals(Opcodes.Party.CHANNEL2.ordinal(), response.readUnsignedByte());
        assertEquals(Opcodes.Error.SECURE_ONLY.ordinal() + 1, response.readUnsignedByte());
        assertFalse(plain.unlocked);
    }

    @Test
    void cancellingReleasesBothSeatsAndOldTokensCannotCancelNewHolds() {
        Session host = user(), viewer = user(), late = user();
        PartyController.create2(host, "", FAMILY, 1, 3, PartyPolicy.OPEN);
        Party party = host.getParty();
        PartyController.request(viewer, FAMILY, 2, party.getCode(), 0, "");
        InputBuffer notice = packet(viewer);
        assertEquals(Opcodes.Party.RESERVED.ordinal(), notice.readUnsignedByte());
        long token = notice.readLong();
        PartyController.confirm(viewer, token ^ 1, Clock.now());
        assertEquals(Opcodes.Error.RESERVATION_EXPIRED.ordinal(), packet(viewer).readUnsignedByte());
        assertNotNull(party.check(late));
        assertTrue(PartyController.leave(viewer));
        assertNull(party.check(late));
        PartyController.confirm(viewer, token, Clock.now());
        assertNull(viewer.getParty());
        assertEquals(1, party.getPlayers());
    }

    @Test
    void leaveCancelsPendingPrivateCreateBeforePublication() {
        Session host = user();
        synchronized (PartyController.class) {
            // Even a fast worker cannot finish publishing until this command sequence completes.
            PartyController.createLocked(host, "private", FAMILY, 1, 4, PartyPolicy.OPEN, "secret");
            assertTrue(PartyController.leave(host));
            assertFalse(PartyController.leave(host));
            assertNull(host.getParty());
        }
    }

    @Test
    void legacyCodesCannotBypassPolicyAndNewClientsCanJoinLegacyRooms() {
        Session host = user(), legacy = user(), viewer = user();
        legacy.setExtensions(0);
        PartyController.create2(host, "", FAMILY, 1, 4, PartyPolicy.OPEN.lock("private"));
        Party party = host.getParty();
        PartyController.join(legacy, party.getCode(), FAMILY, 1);
        assertNull(legacy.getParty());
        assertEquals(Opcodes.Error.PARTY_NOT_FOUND.ordinal(), packet(legacy).readUnsignedByte());
        PartyController.create(legacy, "", FAMILY, 1, 4);
        PartyController.request(viewer, FAMILY, 1, "", 0, "");
        var notice = packet(viewer);
        assertEquals(Opcodes.Party.RESERVED.ordinal(), notice.readUnsignedByte());
        PartyController.confirm(viewer, notice.readLong(), Clock.now());
        assertSame(legacy.getParty(), viewer.getParty());
    }

    @Test
    void nonceIsSingleUse() {
        Latency latency = new Latency();
        long nonce = latency.challenge(50);
        latency.echo(nonce + 1, 51);
        assertEquals(-1, latency.sample(51));
        latency.echo(nonce, 77);
        latency.echo(nonce, 99);
        assertEquals(27, latency.sample(100));
        assertEquals(-1, latency.sample(16_000));
    }
}
