package com.openrac.server.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.common.net.packets.out.DataPacket;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.net.packets.out.RelayPacket;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.PartyRequests;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.game.relay.RelayPayloads;
import com.openrac.server.game.maps.CustomMap;
import com.openrac.server.game.maps.MapFiles;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.SessionConstants;

import java.util.List;

/**
 * Checks how a dropped member takes its place back on a new connection, and when it cannot.
 */

@DisplayName("Resume Controller Tests")
class ResumeControllerTests extends ClientTestCase {
    @Test
    @DisplayName("A dropped member keeps its id and slot, and comes back on a new connection")
    void testResume() {
        Client host = connectResuming("Ratchet");
        String code = host.create();
        Client member = connectResuming("Clank");

        member.join(code, 2);
        host.receiveParty(Opcodes.Party.JOINED);

        int id = member.id;
        long token = member.resumeToken;

        member.channel.close();
        assertNotice(host, id, false);
        // No LEFT: the slot waits.
        host.assertSilent();

        Client back = connectResuming("Clank");

        Assertions.assertNotEquals(id, back.id);

        back.send(PartyRequests.resume(code, id, token));
        back.readGreeting();
        Assertions.assertEquals(id, back.id);

        InputBuffer info = back.receiveParty(Opcodes.Party.INFO);

        Assertions.assertEquals(code, info.readString());
        Assertions.assertEquals(host.id, info.readInt());
        Assertions.assertEquals(2, info.readUnsignedByte());
        assertNotice(host, id, true);

        // It is a member again, on the new connection.
        back.send(new DataPacket(0, new byte[] {42}));
        Assertions.assertEquals(id, host.receive(Packets.DATA).readInt());
    }

    @Test
    @DisplayName("TLS token restores the verified player without an account exchange")
    void testTokenOnly() throws Exception {
        ServerKeys.install(TestKeys.create());
        try {
            Client original = connectSecure();
            Session owner = SessionController.get(original.id);
            owner.identify("Player", "a".repeat(64), "b".repeat(64), 23);
            owner.setCard(new PlayerCard(1, "", 0, "1", "abc", false, "none", true));
            PartyController.create(owner, "Room", "rac3-60-1", 1, 8);
            String room = owner.getParty().getCode();
            int slot = owner.getParty().getSlot(owner);
            original.channel.close();
            Assertions.assertTrue(owner.isAway());
            Client fresh = connectSecure();
            fresh.send(PartyRequests.resume(room, original.id, original.resumeToken));
            fresh.readGreeting();
            Assertions.assertEquals(original.id, fresh.id);
            Assertions.assertEquals(23, SessionController.get(fresh.id).getAccountId());
            fresh.receive(Packets.SECURE_UDP);
            Assertions.assertEquals(room, fresh.receiveParty(Opcodes.Party.INFO).readString());
            fresh.receiveParty(Opcodes.Party.SLOTS);
            fresh.receive(Packets.ROSTER);
            Assertions.assertEquals(slot, owner.getParty().getSlot(owner));
            MembershipController.leave(owner);
            fresh.channel.close();
            Client lobby = connectSecure();
            lobby.send(PartyRequests.resume("", original.id, original.resumeToken));
            lobby.readGreeting();
            Assertions.assertEquals(original.id, lobby.id);
            lobby.receive(Packets.SECURE_UDP);
            lobby.receive(Packets.ROOMS);
        } finally {
            ServerKeys.install(null);
        }
    }

    @Test
    @DisplayName("A client that counts gets the lasting events its old connection lost, in order")
    void testReplay() throws Exception {
        ServerKeys.install(TestKeys.create());
        try {
            Client original = connectSecure();
            Session owner = SessionController.get(original.id);
            owner.identify("Player", "a".repeat(64), "b".repeat(64), 23);
            owner.setCard(new PlayerCard(1, "", 0, "1", "abc", false, "none", true));
            Client peer = connect("Clank");
            Session other = SessionController.get(peer.id);
            PartyController.create(owner, "Room", "game-1", 1, 8);
            String room = owner.getParty().getCode();
            original.receiveParty(Opcodes.Party.INFO);
            other.setParty(owner.getParty());
            owner.getParty().add(other);
            owner.getParty().admit(other);
            original.channel.outboundMessages().clear();

            relay(peer, RoomChannel.UNIT_MESSAGE, 1);
            relay(peer, RoomChannel.UNIT_MESSAGE, 2);
            relay(original, RoomChannel.UNIT_MESSAGE, 7);
            Assertions.assertEquals(List.of(1, 2), tags(original.receiveRelays()));

            original.channel.close();
            relay(peer, RoomChannel.WEAPON_FIRE, 3);
            relay(peer, RoomChannel.UNIT_MESSAGE, 4);
            relay(peer, RoomChannel.DAMAGE_EVENT, 5);

            // The second frame never arrived, so the client counted one.
            Client fresh = connectSecure();
            fresh.send(PartyRequests.resume(room, original.id, original.resumeToken, 1));

            InputBuffer offer = fresh.readGreeting();
            offer.readString();
            Assertions.assertEquals(original.id, fresh.id);
            Assertions.assertEquals(1, offer.readInt());

            fresh.receive(Packets.SECURE_UDP);
            fresh.receiveParty(Opcodes.Party.INFO);
            fresh.receiveParty(Opcodes.Party.SLOTS);
            fresh.receive(Packets.ROSTER);
            fresh.receiveParty(Opcodes.Party.ROLES);
            relay(peer, RoomChannel.UNIT_MESSAGE, 6);
            Assertions.assertEquals(List.of(2, 4, 5, 6), tags(fresh.receiveRelays()));
        } finally {
            ServerKeys.install(null);
        }
    }

    @Test
    @DisplayName("A verified player gets its own ticket back with RESUME, after the datagram keys")
    void testMaps() throws Exception {
        CustomMap map = MapFiles.createMap(1, 41, "Docks", 100);
        ServerKeys.install(TestKeys.create());
        MapController.publish(List.of(map));
        try {
            Client original = connectSecure(0x10fff);
            // Nobody hears of maps before the login.
            original.assertSilent();
            Session owner = SessionController.get(original.id);
            owner.identify("Player", "a".repeat(64), "b".repeat(64), 23);
            owner.setCard(new PlayerCard(1, "", 0, "1", "abc", false, "none", true));
            MapController.welcome(owner);
            byte[] ticket = readTicket(original);
            PartyController.create(owner, "Room", "rac3-60-1", 1, 8);
            owner.getParty().getSettings().getMap().setMap(map);
            String room = owner.getParty().getCode();
            original.channel.close();

            Client fresh = connectSecure(0x10fff);
            fresh.send(PartyRequests.resume(room, original.id, original.resumeToken));
            fresh.readGreeting();
            fresh.receive(Packets.SECURE_UDP);
            Assertions.assertArrayEquals(ticket, readTicket(fresh));
            fresh.receiveParty(Opcodes.Party.INFO);
            InputBuffer notice = fresh.receive(Packets.MAPS);
            Assertions.assertEquals(Opcodes.Maps.ROOM_MAP.ordinal(), notice.readUnsignedByte());
            notice.readInt();
            Assertions.assertEquals(1, notice.readUnsignedShort());
            fresh.receiveParty(Opcodes.Party.SLOTS);
            MembershipController.leave(owner);
        } finally {
            MapController.close();
            ServerKeys.install(null);
        }
    }

    /**
     * @param client A client that was just sent an offer.
     * @return Its ticket.
     */

    private static byte[] readTicket(Client client) {
        InputBuffer offer = client.receive(Packets.MAPS);
        byte[] ticket = new byte[16];

        Assertions.assertEquals(Opcodes.Maps.OFFER.ordinal(), offer.readUnsignedByte());
        offer.buffer().get(ticket);

        return ticket;
    }

    @Test
    @DisplayName("A wrong token takes nothing")
    void testWrongToken() {
        Client host = connectResuming("Ratchet");
        String code = host.create();
        Client member = connectResuming("Clank");

        member.join(code, 2);
        host.receiveParty(Opcodes.Party.JOINED);
        member.channel.close();
        assertNotice(host, member.id, false);

        Client thief = connectResuming("Nefarious");

        thief.send(PartyRequests.resume(code, member.id, member.resumeToken ^ 1));
        Assertions.assertEquals(Opcodes.Error.RESUME_REFUSED, thief.receiveError());
        host.assertSilent();
    }

    @Test
    @DisplayName("A slot goes after two minutes, and then nobody takes it")
    void testExpiry() {
        // An older client's host is never quiet; only the slot's time counts.
        Client host = connect("Ratchet");

        String code = host.create();
        Client member = connectResuming("Clank");

        member.join(code, 2);
        host.receiveParty(Opcodes.Party.JOINED);

        long dropped = Clock.now();

        member.channel.close();
        assertNotice(host, member.id, false);

        SweepController.sweep(dropped + SessionConstants.RESUME_SECONDS * 1000L - 2000L);
        host.assertSilent();

        SweepController.sweep(dropped + SessionConstants.RESUME_SECONDS * 1000L + 2000L);
        Assertions.assertEquals(member.id, host.receiveParty(Opcodes.Party.LEFT).readInt());

        Client late = connectResuming("Clank");

        late.send(PartyRequests.resume(code, member.id, member.resumeToken));
        Assertions.assertEquals(Opcodes.Error.RESUME_REFUSED, late.receiveError());
    }

    @Test
    @DisplayName("A second RESUME moves the session on and shuts the first connection out")
    void testTwoResumes() {
        Client host = connectResuming("Ratchet");
        String code = host.create();
        Client member = connectResuming("Clank");

        member.join(code, 2);
        host.receiveParty(Opcodes.Party.JOINED);

        int id = member.id;

        // Back before the server saw the old connection go.
        Client first = connectResuming("Clank");

        first.send(PartyRequests.resume(code, id, member.resumeToken));
        first.readGreeting();
        first.receiveParty(Opcodes.Party.INFO);
        Assertions.assertFalse(member.channel.isActive());
        assertNotice(host, id, true);

        Client second = connectResuming("Clank");

        second.send(PartyRequests.resume(code, id, member.resumeToken));
        second.readGreeting();
        second.receiveParty(Opcodes.Party.INFO);
        Assertions.assertFalse(first.channel.isActive());
        assertNotice(host, id, true);
        host.assertSilent();
    }

    private Client connectSecure() {
        return connectSecure(0xfff);
    }

    private Client connectSecure(int extensions) {
        Client client = new Client();
        clients.add(client);
        HelloPacket greeting = new HelloPacket("1", "Guest", 255, 1, "abc",
                DiscRegion.PAL, 8);
        greeting.writeString("none");
        greeting.writeInt(extensions);
        client.send(greeting);
        InputBuffer offer = client.readGreeting();
        Assertions.assertTrue(SessionController.get(client.id).hasAdminProtocol());
        Assertions.assertEquals(64, offer.readString().length());
        Assertions.assertEquals(123, offer.readUnsignedByte());
        Assertions.assertEquals(0, offer.size());
        return client;
    }

    /**
     * Sends an event to every other member.
     * @param sender The member that sends it.
     * @param channel Its channel.
     * @param tag A byte that tells events apart.
     */

    private static void relay(Client sender, RoomChannel channel, int tag) {
        sender.send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.createRoom(channel, tag)));
    }

    /**
     * @param payloads Relay payloads.
     * @return Their tags.
     */

    private static List<Integer> tags(List<byte[]> payloads) {
        return payloads.stream().map(payload -> (int) payload[4]).toList();
    }
}
