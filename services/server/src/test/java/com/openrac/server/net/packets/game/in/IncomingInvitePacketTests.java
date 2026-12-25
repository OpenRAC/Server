package com.openrac.server.net.packets.game.in;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.values.InviteStatus;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.server.controllers.InviteController;
import com.openrac.server.controllers.LobbyController;
import com.openrac.server.controllers.MembershipController;
import com.openrac.server.controllers.ReservationController;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.AdmissionStage;
import com.openrac.server.game.party.PartyPolicy;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Set;

/**
 * Checks the invitation payload and the normal confirmation path on embedded links.
 */

@DisplayName("Incoming Invite Packet Tests")
class IncomingInvitePacketTests {
    private final Session host = connect();
    private final Session guest = connect();
    private final Session other = connect();

    /**
     * Opens a hidden game with a password, so only an invitation leads into it.
     * @throws Exception When the server's key cannot be created.
     */

    @BeforeEach
    void open() throws Exception {
        ServerKeys.install(TestKeys.create());

        PartyPolicy policy = new PartyPolicy(RoomConstants.LIST_HIDDEN, 2, 1, Set.of(), Set.of(), null).lock("secret");

        ReservationController.open(host, "Game", "rac3-60-1", 1, 4, policy);
    }

    /**
     * Takes everybody out of the game and forgets the invitations.
     */

    @AfterEach
    void close() {
        for (Session peer : List.of(guest, other, host)) {
            MembershipController.leave(peer);
            LobbyController.leave(peer);
            SessionController.remove(peer);
            getChannel(peer).finishAndReleaseAll();
        }

        InviteController.expire(Long.MAX_VALUE);
        ServerKeys.install(null);
    }

    /**
     * @return A new player whose client knows rooms and invitations.
     */

    private static Session connect() {
        Session peer = new Session(new EmbeddedChannel(), "player", true, true, true);

        peer.getClient().describe(1, "", DiscRegion.PAL, 8);
        peer.getClient().enableChat(false);
        peer.getClient().setExtensions(CapabilityConstants.EXT_FILTERS | CapabilityConstants.EXT_ROOMS | CapabilityConstants.EXT_INVITES);
        peer.setCard(new PlayerCard(1, "", 0, "1", "abc", false, "none", false));
        SessionController.add(peer);

        return peer;
    }

    /**
     * Sends an INVITE request.
     * @param peer The player asking.
     * @param now When it asks.
     * @param request The request's bytes, its opcode first.
     */

    private static void ask(Session peer, long now, ByteBuffer request) {
        IncomingInvitePacket.receive(peer, new InputBuffer(request.array()), now);
    }

    /**
     * Reads a player's next packet, which has to be of one kind.
     * @param peer The player.
     * @param type The packet expected.
     * @param opcode The opcode expected.
     * @return What follows the opcode.
     */

    private static InputBuffer read(Session peer, Packets type, Enum<?> opcode) {
        OutgoingPacket packet = getChannel(peer).readOutbound();
        InputBuffer payload = new InputBuffer(packet.toByteArray());

        Assertions.assertEquals(type.ordinal(), payload.readUnsignedByte());
        Assertions.assertEquals(opcode.ordinal(), payload.readUnsignedByte());

        return payload;
    }

    /**
     * Invites the guest to the host's game.
     * @return The invitation's id, as the guest was told.
     */

    private long invite() {
        ask(host, 1000, ByteBuffer.allocate(5).put((byte) 0).putInt(guest.getId()));

        InputBuffer note = read(guest, Packets.INVITE, Opcodes.InviteReply.INVITATION);
        long id = note.readLong();

        Assertions.assertEquals(60, note.readUnsignedByte());
        Assertions.assertEquals(host.getId(), note.readInt());

        return id;
    }

    /**
     * Takes an invitation for one local player.
     * @param peer The player.
     * @param id The invitation's id.
     * @param now When it accepts.
     */

    private static void accept(Session peer, long id, long now) {
        ask(peer, now, ByteBuffer.allocate(10).put((byte) 1).putLong(id).put((byte) 1));
    }

    /**
     * @param peer A player.
     * @return Its embedded connection.
     */

    private static EmbeddedChannel getChannel(Session peer) {
        return (EmbeddedChannel) peer.getChannel();
    }

    @Test
    @DisplayName("An invitation lets its recipient alone past the password, once")
    void testSingleRecipient() {
        long id = invite();

        accept(other, id, 2000);
        read(other, Packets.ERROR, Opcodes.Error.PARTY_NOT_FOUND);
        accept(guest, id, 2000);
        read(guest, Packets.INVITE, Opcodes.InviteReply.REMOVED);
        read(guest, Packets.INVITE, Opcodes.InviteReply.GAME);

        long token = read(guest, Packets.PARTY, Opcodes.Party.RESERVED).readLong();

        accept(guest, id, 2001);
        read(guest, Packets.ERROR, Opcodes.Error.PARTY_NOT_FOUND);
        ReservationController.confirm(guest, token, Clock.now());
        Assertions.assertSame(host.getParty(), guest.getParty());
        Assertions.assertNotNull(AdmissionRules.check(host.getParty(), other, other.getPlayers(), AdmissionStage.ASKING));
    }

    @Test
    @DisplayName("Only the host returns a member's clock sample, once and unchanged")
    void testProbe() {
        accept(guest, invite(), 2000);
        read(guest, Packets.INVITE, Opcodes.InviteReply.REMOVED);
        read(guest, Packets.INVITE, Opcodes.InviteReply.GAME);
        ReservationController.confirm(guest, read(guest, Packets.PARTY, Opcodes.Party.RESERVED).readLong(), Clock.now());
        getChannel(host).outboundMessages().clear();
        getChannel(guest).outboundMessages().clear();

        LobbyController.sendProbe(guest, 500L);
        Assertions.assertEquals(guest.getId(), read(host, Packets.ROOMS, Opcodes.RoomReply.PROBE).readInt());

        // Neither another player nor another sample is an answer.
        LobbyController.returnProbe(other, guest.getId(), 500L);
        LobbyController.returnProbe(host, guest.getId(), 501L);
        Assertions.assertNull(getChannel(guest).readOutbound());

        LobbyController.returnProbe(host, guest.getId(), 500L);

        InputBuffer echo = read(guest, Packets.ROOMS, Opcodes.RoomReply.ECHO);

        Assertions.assertEquals(host.getId(), echo.readInt());
        Assertions.assertEquals(500L, echo.readLong());

        LobbyController.returnProbe(host, guest.getId(), 500L);
        Assertions.assertNull(getChannel(guest).readOutbound());
    }

    @Test
    @DisplayName("A friend's game can be joined from the directory only while it is open")
    void testFriendJoin() {
        ByteBuffer join = ByteBuffer.allocate(6).put((byte) 3).putInt(host.getId()).put((byte) 1);

        ask(guest, 1000, join);
        read(guest, Packets.ERROR, Opcodes.Error.PARTY_NOT_FOUND);

        host.getParty().getSettings().apply(PartyPolicy.open, host.getParty().getSettings().isExtended());
        ask(guest, 1001, ByteBuffer.allocate(6).put((byte) 4).putInt(0).put((byte) 1));

        InputBuffer page = read(guest, Packets.INVITE, Opcodes.InviteReply.DIRECTORY);

        Assertions.assertEquals(0, page.readUnsignedByte());
        Assertions.assertEquals(2, page.readUnsignedByte());
        Assertions.assertEquals(host.getId(), page.readInt());
        page.readString();
        page.readLong();
        page.readString();
        Assertions.assertEquals(host.getParty().getCode(), page.readString());

        ask(guest, 1002, join);
        read(guest, Packets.INVITE, Opcodes.InviteReply.GAME);
        ReservationController.confirm(guest, read(guest, Packets.PARTY, Opcodes.Party.RESERVED).readLong(), Clock.now());
        Assertions.assertSame(host.getParty(), guest.getParty());
    }

    @Test
    @DisplayName("A player of the other game is neither listed nor invited, and cannot follow a friend")
    void testOtherGame() {
        host.getParty().getSettings().apply(PartyPolicy.open, host.getParty().getSettings().isExtended());
        guest.getClient().play("rac4-online-1");
        getChannel(host).outboundMessages().clear();
        getChannel(guest).outboundMessages().clear();

        ask(host, 1000, ByteBuffer.allocate(5).put((byte) 0).putInt(guest.getId()));
        Assertions.assertEquals(InviteStatus.REFUSED.ordinal(), read(host, Packets.INVITE, Opcodes.InviteReply.STATUS).readUnsignedByte());
        Assertions.assertNull(getChannel(guest).readOutbound());

        ask(guest, 1001, ByteBuffer.allocate(6).put((byte) 3).putInt(host.getId()).put((byte) 1));
        read(guest, Packets.ERROR, Opcodes.Error.PARTY_NOT_FOUND);

        ask(guest, 1002, ByteBuffer.allocate(6).put((byte) 4).putInt(0).put((byte) 1));

        InputBuffer page = read(guest, Packets.INVITE, Opcodes.InviteReply.DIRECTORY);

        Assertions.assertEquals(0, page.readUnsignedByte());
        Assertions.assertEquals(0, page.readUnsignedByte());
    }

    @Test
    @DisplayName("A declined or expired invitation leads nowhere")
    void testDeclinedAndExpired() {
        long id = invite();

        ask(guest, 1001, ByteBuffer.allocate(9).put((byte) 2).putLong(id));
        read(guest, Packets.INVITE, Opcodes.InviteReply.REMOVED);
        accept(guest, id, 1100);
        read(guest, Packets.ERROR, Opcodes.Error.PARTY_NOT_FOUND);

        accept(guest, invite(), 61_000);
        read(guest, Packets.INVITE, Opcodes.InviteReply.REMOVED);
        read(guest, Packets.ERROR, Opcodes.Error.PARTY_NOT_FOUND);
    }

    @Test
    @DisplayName("A block made while the seat is held keeps the guest out")
    void testBlockDuringReservation() {
        accept(guest, invite(), 2000);
        read(guest, Packets.INVITE, Opcodes.InviteReply.REMOVED);
        read(guest, Packets.INVITE, Opcodes.InviteReply.GAME);

        long token = read(guest, Packets.PARTY, Opcodes.Party.RESERVED).readLong();
        Connection source = new Connection(null);

        source.setSession(host);
        new IncomingRoomsPacket().handle(source, new InputBuffer(ByteBuffer.allocate(10).put((byte) 1).put((byte) 1).putLong(-guest.getId()).array()));
        ReservationController.confirm(guest, token, Clock.now());
        read(guest, Packets.ERROR, Opcodes.Error.PARTY_NOT_FOUND);
        Assertions.assertNull(guest.getParty());
        Assertions.assertEquals(0, ReservationController.getReserved(host.getParty(), null, Clock.now()));
    }

    @Test
    @DisplayName("An invitation cannot override the rule on controllers")
    void testCardRule() {
        long id = invite();

        guest.setCard(new PlayerCard(0, "", 1, "1", "abc", false, "none", false));
        accept(guest, id, 2000);
        read(guest, Packets.INVITE, Opcodes.InviteReply.REMOVED);
        read(guest, Packets.ERROR, Opcodes.Error.FILTERED);
        Assertions.assertNull(guest.getParty());
    }
}
