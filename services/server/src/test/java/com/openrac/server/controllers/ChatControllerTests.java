package com.openrac.server.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.out.ChatPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.net.packets.values.ChatRefusal;
import com.openrac.common.utils.Clock;
import com.openrac.server.Client;
import com.openrac.server.system.constants.ChatConstants;

import java.nio.charset.StandardCharsets;

/**
 * Checks who hears a line or a whisper, and in which form.
 */

@DisplayName("Chat Controller Tests")
class ChatControllerTests extends ChatTestCase {
    @Test
    @DisplayName("A new key can send quick messages but cannot whisper")
    void testQuickOnly() {
        Client sender = enterRoom();
        Client receiver = enterRoom();
        readRoster(sender);
        SessionController.get(sender.id).identify("Player", "e".repeat(64), "d".repeat(64), 12);
        sender.send(createWhisper(receiver.id));
        Assertions.assertEquals(0, sender.receive(Packets.WHISPER).readUnsignedByte());
        receiver.assertSilent();
        changeRoom(sender, 9);
        readRoster(receiver);
        sender.send(createChat(0, 0, "hi".getBytes(StandardCharsets.UTF_8)));
        InputBuffer refusal = sender.receive(Packets.CHAT2);
        Assertions.assertEquals(sender.id, refusal.readInt());
        Assertions.assertEquals(ChatConstants.REFUSED_CHANNEL, refusal.readUnsignedByte());
        Assertions.assertEquals(ChatRefusal.QUICK_ONLY.ordinal(), refusal.readUnsignedByte());
        refusal.readInt();
        Assertions.assertEquals(0, refusal.size());
        sender.send(createChat(0, 0, "Nice shot!".getBytes(StandardCharsets.UTF_8)));
        sender.receiveParty(Opcodes.Party.EVIDENCE);
        Assertions.assertEquals(sender.id, sender.receive(Packets.CHAT2).readInt());
        sender.send(createChat(0, 1, new byte[]{1}));
        sender.receiveParty(Opcodes.Party.EVIDENCE);
        Assertions.assertEquals(sender.id, sender.receive(Packets.CHAT2).readInt());
    }

    @Test
    @DisplayName("Private receipts cross rooms, blocks work both ways and missing peers answer")
    void testWhisper() {
        Client first = enterRoom();
        Client second = enterRoom();
        readRoster(first);
        changeRoom(second, 3);
        readRoster(first);
        first.send(createWhisper(second.id));
        InputBuffer receipt = second.receiveParty(Opcodes.Party.EVIDENCE);
        Assertions.assertEquals(first.id, receipt.readInt());
        Assertions.assertEquals(1234, receipt.readInt());
        OutgoingPacket references = new OutgoingPacket(1);
        references.writeBytes(receipt.readRemainingBytes());
        Assertions.assertEquals(1, SessionController.get(second.id).getEvidence().getReceipts().match(first.id,
                new InputBuffer(references.toByteArray()), Clock.now()).size());
        Assertions.assertArrayEquals(first.receive(Packets.WHISPER).readRemainingBytes(), second.receive(Packets.WHISPER).readRemainingBytes());
        OutgoingPacket block = new OutgoingPacket(26, 1);
        block.writeUnsignedByte(1);
        block.writeLong(-first.id);
        second.send(block);
        first.send(createWhisper(second.id));
        second.send(createWhisper(first.id));
        Assertions.assertEquals(0, first.receive(Packets.WHISPER).readUnsignedByte());
        Assertions.assertEquals(0, second.receive(Packets.WHISPER).readUnsignedByte());
        first.send(createWhisper(Integer.MAX_VALUE));
        Assertions.assertEquals(0, first.receive(Packets.WHISPER).readUnsignedByte());
        second.assertSilent();
    }

    @Test
    @DisplayName("Messages reach the right audience and legacy clients get translated text")
    void testAudience() {
        Client host = joinLobby();
        Client city = joinLobby();
        host.receive(Packets.ROSTER);
        String code = host.create();
        host.receive(Packets.ROSTER);
        city.receive(Packets.ROSTER);

        Client legacy = connect("Guest");
        legacy.join(code, 2);
        host.receiveParty(Opcodes.Party.JOINED);
        host.receive(Packets.ROSTER);
        byte[] body = "N1234 żółty".getBytes(StandardCharsets.UTF_8);
        host.send(createChat(1, 0, body));
        Assertions.assertEquals(host.id, host.receive(Packets.CHAT2).readInt());
        Assertions.assertEquals(host.id, legacy.receive(Packets.CHAT).readInt());

        legacy.send(new ChatPacket("ok"));
        Assertions.assertEquals(legacy.id, host.receive(Packets.CHAT2).readInt());
        legacy.receive(Packets.CHAT);
        host.send(createChat(0, 0, body));
        host.send(createChat(2, 0, body));
        city.assertSilent();
        legacy.assertSilent();
        host.assertSilent();

        host.send(new PartyPacket(Opcodes.Party.LEAVE));
        city.receive(Packets.ROSTER);
        host.receive(Packets.ROSTER);
        city.send(createChat(0, 0, body));
        Assertions.assertEquals(city.id, host.receive(Packets.CHAT2).readInt());
    }
}
