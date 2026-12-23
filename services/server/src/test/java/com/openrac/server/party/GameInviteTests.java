package com.openrac.server.party;

import com.openrac.TestKeys;
import com.openrac.identity.ServerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.chat.LobbyRooms;
import com.openrac.server.chat.PlayerCard;
import com.openrac.server.net.Connection;
import com.openrac.utils.Clock;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Set;

/** Exercises the invitation payload and the normal confirmation path on embedded links. */
class GameInviteTests {
    private final Session host = user();
    private final Session guest = user();
    private final Session other = user();

    private Session user() {
        Session peer = new Session(new EmbeddedChannel(), "player", true, true, true);
        peer.setClient(1, "", DiscRegion.PAL, 8);
        peer.enableChat(false);
        peer.setExtensions(NetworkConstants.EXT_FILTERS | NetworkConstants.EXT_ROOMS | NetworkConstants.EXT_INVITES);
        peer.setCard(new PlayerCard(1, "", 0, "1", "abc", false, "none", false));
        SessionRegistry.add(peer);
        return peer;
    }

    private InputBuffer read(Session peer, Packets type, int op) {
        OutgoingPacket packet = ((EmbeddedChannel)peer.getChannel()).readOutbound();
        InputBuffer in = new InputBuffer(packet.toByteArray());
        Assertions.assertEquals(type.ordinal(), in.readUnsignedByte());
        Assertions.assertEquals(op, in.readUnsignedByte());
        return in;
    }

    @BeforeEach
    void setup() throws Exception {
        ServerKeys.install(TestKeys.create());
        PartyPolicy policy = new PartyPolicy(NetworkConstants.LIST_HIDDEN, 2, 1, Set.of(), Set.of(), null).lock("secret");
        PartyController.create2(host, "Game", "rac3-60-1", 1, 4, policy);
    }

    @AfterEach
    void close() {
        for (Session peer : List.of(guest, other, host)) {
            PartyController.leave(peer);
            LobbyRooms.leave(peer);
            SessionRegistry.remove(peer);
            ((EmbeddedChannel)peer.getChannel()).finishAndReleaseAll();
        }
        GameInvites.expire(Long.MAX_VALUE);
        ServerKeys.install(null);
    }

    private long invite() {
        GameInvites.receive(host, new InputBuffer(ByteBuffer.allocate(5).put((byte)0).putInt(guest.getId()).array()), 1000);
        InputBuffer note = read(guest, Packets.INVITE, 0);
        long id = note.readLong();
        Assertions.assertEquals(60, note.readUnsignedByte());
        Assertions.assertEquals(host.getId(), note.readInt());
        return id;
    }

    private void accept(Session peer, long id, long now) {
        GameInvites.receive(peer, new InputBuffer(ByteBuffer.allocate(10).put((byte)1).putLong(id).put((byte)1).array()), now);
    }

    @Test
    void testSingleRecipientPasswordGrant() {
        long id = invite();
        accept(other, id, 2000);
        read(other, Packets.ERROR, Opcodes.Error.PARTY_NOT_FOUND.ordinal());
        accept(guest, id, 2000);
        read(guest, Packets.INVITE, 1);
        read(guest, Packets.INVITE, 4);
        long token = read(guest, Packets.PARTY, Opcodes.Party.RESERVED.ordinal()).readLong();
        accept(guest, id, 2001);
        read(guest, Packets.ERROR, Opcodes.Error.PARTY_NOT_FOUND.ordinal());
        PartyController.confirm(guest, token, Clock.now());
        Assertions.assertSame(host.getParty(), guest.getParty());
        Assertions.assertNotNull(host.getParty().check(other));
        ((EmbeddedChannel)host.getChannel()).outboundMessages().clear();
        ((EmbeddedChannel)guest.getChannel()).outboundMessages().clear();
        LobbyRooms.probe(guest, 0, 500L);
        Assertions.assertEquals(guest.getId(), read(host, Packets.ROOMS, 4).readInt());
        LobbyRooms.probe(other, guest.getId(), 500L);
        LobbyRooms.probe(host, guest.getId(), 501L);
        Assertions.assertNull(((EmbeddedChannel)guest.getChannel()).readOutbound());
        LobbyRooms.probe(host, guest.getId(), 500L);
        InputBuffer echo = read(guest, Packets.ROOMS, 5);
        Assertions.assertEquals(host.getId(), echo.readInt());
        Assertions.assertEquals(500L, echo.readLong());
        LobbyRooms.probe(host, guest.getId(), 500L);
        Assertions.assertNull(((EmbeddedChannel)guest.getChannel()).readOutbound());
    }

    @Test
    void testFriendJoinNeedsAnOpenGame() {
        byte[] join = ByteBuffer.allocate(6).put((byte)3).putInt(host.getId()).put((byte)1).array();
        GameInvites.receive(guest, new InputBuffer(join), 1000);
        read(guest, Packets.ERROR, Opcodes.Error.PARTY_NOT_FOUND.ordinal());
        host.getParty().policy = PartyPolicy.OPEN;
        GameInvites.receive(guest, new InputBuffer(new byte[]{4, 0, 0, 0, 0, 1}), 1001);
        InputBuffer page = read(guest, Packets.INVITE, 3);
        Assertions.assertEquals(0, page.readUnsignedByte());
        Assertions.assertEquals(2, page.readUnsignedByte());
        Assertions.assertEquals(host.getId(), page.readInt());
        page.readString();
        page.readLong();
        page.readString();
        Assertions.assertEquals(host.getParty().getCode(), page.readString());
        GameInvites.receive(guest, new InputBuffer(join), 1002);
        read(guest, Packets.INVITE, 4);
        PartyController.confirm(guest, read(guest, Packets.PARTY, Opcodes.Party.RESERVED.ordinal()).readLong(), Clock.now());
        Assertions.assertSame(host.getParty(), guest.getParty());
    }

    @Test
    void testDeclinedAndExpired() {
        long id = invite();
        GameInvites.receive(guest, new InputBuffer(ByteBuffer.allocate(9).put((byte)2).putLong(id).array()), 1001);
        read(guest, Packets.INVITE, 1);
        accept(guest, id, 1100);
        read(guest, Packets.ERROR, Opcodes.Error.PARTY_NOT_FOUND.ordinal());
        accept(guest, invite(), 61_000);
        read(guest, Packets.INVITE, 1);
        read(guest, Packets.ERROR, Opcodes.Error.PARTY_NOT_FOUND.ordinal());
    }

    @Test
    void testGuestBlockSurvivesReconnectWithoutGrantingAccess() throws Exception {
        String install = "c".repeat(64);
        guest.identify("Player", "", install, 0);
        other.identify("Returning", "", install, 0);
        String key = guest.getContactKey();
        Assertions.assertTrue(key.matches("[a-f0-9]{64}"));
        Assertions.assertNotEquals(install, key);
        Assertions.assertEquals(key, other.getContactKey());
        Assertions.assertTrue(other.getPlayerKey().isEmpty());
        PartyPolicy deny = new PartyPolicy(0, 31, 63, Set.of(key), Set.of(), null);
        PartyPolicy allow = new PartyPolicy(0, 31, 63, Set.of(), Set.of(key), null);
        Assertions.assertFalse(deny.permits(other));
        Assertions.assertFalse(allow.permits(other));
        ServerKeys.install(TestKeys.create());
        other.identify("Returning", "", install, 0);
        Assertions.assertNotEquals(key, other.getContactKey());
        Assertions.assertTrue(deny.permits(other));
        other.identify("Member", key, install, 4);
        Assertions.assertEquals(key, other.getContactKey());
        Assertions.assertTrue(allow.permits(other));
    }

    @Test
    void testBlockDuringReservation() {
        accept(guest, invite(), 2000);
        read(guest, Packets.INVITE, 1);
        read(guest, Packets.INVITE, 4);
        long token = read(guest, Packets.PARTY, Opcodes.Party.RESERVED.ordinal()).readLong();
        Connection source = new Connection(null);
        source.setSession(host);
        new LobbyRooms().handle(source, new InputBuffer(ByteBuffer.allocate(10).put((byte)1).put((byte)1).putLong(-guest.getId()).array()));
        PartyController.confirm(guest, token, Clock.now());
        read(guest, Packets.ERROR, Opcodes.Error.PARTY_NOT_FOUND.ordinal());
        Assertions.assertNull(guest.getParty());
        Assertions.assertEquals(0, PartyController.reserved(host.getParty(), null, Clock.now()));
    }

    @Test
    void testInvitationCannotOverrideCardRule() {
        long id = invite();
        guest.setCard(new PlayerCard(0, "", 1, "1", "abc", false, "none", false));
        accept(guest, id, 2000);
        read(guest, Packets.INVITE, 1);
        read(guest, Packets.ERROR, Opcodes.Error.FILTERED.ordinal());
        Assertions.assertNull(guest.getParty());
    }
}
