package com.openrac.server.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.Client;

import java.nio.charset.StandardCharsets;

/**
 * Checks the public rooms: who is put where, who sees whom, and what a newcomer is told.
 */

@DisplayName("Lobby Controller Tests")
class LobbyControllerTests extends ChatTestCase {
    @Test
    @DisplayName("The next arrival goes to the first free room and cannot join a full room")
    void testNamedCapacity() {
        for (int i = 0; i < 64; i++) enterRoom();
        Client next = enterRoom(1);
        OutgoingPacket join = new OutgoingPacket(26, 0);
        join.writeUnsignedByte(0);
        next.send(join);
        Assertions.assertEquals(3, next.receive(Packets.ROOMS).readUnsignedByte());
        next.assertSilent();
    }

    @Test
    @DisplayName("Players of the two games wait in rooms of their own and hear nothing of each other")
    void testLobbyOfEachGame() {
        Client gladiator = enterRoom("rac4-online-1", 0, 16, "DreadZone");
        Client ranger = enterRoom();

        ranger.send(createChat(0, 0, "Hello".getBytes(StandardCharsets.UTF_8)));
        ranger.receiveParty(Opcodes.Party.EVIDENCE);
        ranger.receive(Packets.CHAT2);
        gladiator.assertSilent();

        // The counts of one game's rooms mean nothing in the other.
        LobbyController.sweep(Clock.now());

        InputBuffer counts = gladiator.receive(Packets.ROOMS);

        Assertions.assertEquals(1, counts.readUnsignedByte());
        Assertions.assertEquals(0, counts.readUnsignedByte());
        Assertions.assertEquals(1, counts.readUnsignedByte());
        Assertions.assertEquals(0, counts.size());
    }

    @Test
    @DisplayName("Only new members get room history and counts coalesce")
    void testRoomHistory() {
        Client first = enterRoom();
        changeRoom(first, 8);
        first.send(createChat(0, 0, "Hello".getBytes(StandardCharsets.UTF_8)));
        first.receiveParty(Opcodes.Party.EVIDENCE);
        first.receive(Packets.CHAT2);
        changeRoom(first, 2);
        Client second = enterRoom();
        second.assertSilent();
        changeRoom(second, 8);
        second.receiveParty(Opcodes.Party.EVIDENCE);
        InputBuffer replay = second.receive(Packets.ROOMS);
        Assertions.assertEquals(2, replay.readUnsignedByte());
        Assertions.assertEquals(8, replay.readUnsignedByte());
        Assertions.assertEquals(first.id, replay.readInt());
        long now = Clock.now();
        LobbyController.sweep(now);
        Assertions.assertEquals(1, first.receive(Packets.ROOMS).readUnsignedByte());
        LobbyController.sweep(now + 1);
        first.assertSilent();
    }

    @Test
    @DisplayName("Legacy viewers keep a bounded window and hear the same public chat")
    void testLobbyOverflow() {
        Assertions.assertEquals(64, CapabilityConstants.CLIENT_CHAT);
        Assertions.assertEquals(17, Packets.CHAT2.ordinal());
        Assertions.assertEquals(18, Packets.CARD.ordinal());
        Assertions.assertEquals(19, Packets.ROSTER.ordinal());
        Client first = joinLobby();
        Assertions.assertEquals("FreeBSD", SessionController.get(first.id).getCard().label());
        for (int i = 1; i < 32; i++) {
            joinLobby();
            first.receive(Packets.ROSTER);
        }

        Client overflow = joinLobby();
        first.receive(Packets.ROSTER);
        overflow.send(createChat(0, 1, new byte[]{7}));
        overflow.receive(Packets.ROSTER);
        InputBuffer echo = overflow.receive(Packets.CHAT2);
        Assertions.assertEquals(overflow.id, echo.readInt());
        Assertions.assertEquals(0, echo.readUnsignedByte());
        Assertions.assertEquals(1, echo.readUnsignedByte());
        Assertions.assertEquals(123, echo.readInt());
        Assertions.assertArrayEquals(new byte[]{7}, echo.readRemainingBytes());
        first.receive(Packets.ROSTER);
        Assertions.assertEquals(overflow.id, first.receive(Packets.CHAT2).readInt());
    }

    @Test
    @DisplayName("Only clients that opted into chat receive city rosters and messages")
    void testSubscribers() {
        Client both = connectGame(126, DiscRegion.PAL);
        Client discovery = connectGame(62, DiscRegion.PAL);
        Client chatOnly = connectGame(94, DiscRegion.NTSC_U);
        Client legacy = connect("Guest");

        both.send(createCard("FreeBSD", 0));
        both.receive(Packets.ROSTER);
        chatOnly.assertSilent();
        chatOnly.send(createCard("FreeBSD", 1));
        both.receive(Packets.ROSTER);
        chatOnly.receive(Packets.ROSTER);
        both.send(createChat(0, 1, new byte[]{4}));
        Assertions.assertEquals(both.id, chatOnly.receive(Packets.CHAT2).readInt());
        Assertions.assertEquals(both.id, both.receive(Packets.CHAT2).readInt());
        discovery.assertSilent();
        legacy.assertSilent();
    }
}
