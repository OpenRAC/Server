package com.openrac.server.game.voice;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.server.SecureTestCase;
import com.openrac.server.controllers.LobbyController;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.rac3.RoomSettings;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

/**
 * Checks who hears a speaker, in a public room and in a party with and without teams.
 */

@DisplayName("Voice Router Tests")
class VoiceRouterTests extends SecureTestCase {
    @Test
    @DisplayName("Lobby voice uses a flat authenticated audience and expires on departure")
    void testLobbyVoice() throws Exception {
        SecurePeer host = new SecurePeer(131);
        SecurePeer member = new SecurePeer(131);
        SecurePeer other = new SecurePeer();
        try {
            LobbyController.enter(host.session);
            host.packet(Packets.ROOMS);
            host.packet(Packets.ROSTER);
            host.packet(Packets.VOICE_ROSTER);
            LobbyController.enter(member.session);
            member.packet(Packets.ROOMS);
            member.packet(Packets.ROSTER);
            ByteBuffer roster = ByteBuffer.wrap(member.packet(Packets.VOICE_ROSTER));
            int revision = roster.getInt();
            Assertions.assertEquals(0, roster.get());
            Assertions.assertEquals(2, roster.get());
            host.bind(1);
            member.bind(1);
            other.bind(1);
            byte[] frame = ByteBuffer.allocate(9).putInt(revision).putInt(1).put((byte) 7).array();
            host.send(host.seal(1, 1, frame));
            Assertions.assertEquals(host.id, ByteBuffer.wrap(member.read(1)).getInt());
            Assertions.assertNull(udp.readOutbound());
            host.session.getAccess().setVoiceMuted(true);
            host.send(host.seal(1, 2, frame));
            Assertions.assertArrayEquals(new byte[]{2}, host.read(3));
            host.session.getAccess().setVoiceMuted(false);
            LobbyController.leave(member.session);
            host.send(host.seal(1, 3, frame));
            Assertions.assertNull(udp.readOutbound());
        } finally {
            LobbyController.leave(host.session);
            LobbyController.leave(member.session);
        }
    }

    @Test
    @DisplayName("Voice routes privately, with a rate limit and mute")
    void testPrivateRouting() throws Exception {
        SecurePeer host = new SecurePeer();
        SecurePeer member = new SecurePeer();
        SecurePeer other = new SecurePeer();
        Party party = new Party("ABC", host.session, "", "rac3-60-1", 8);
        host.session.setParty(party);
        member.session.setParty(party);
        other.session.setParty(new Party("DEF", other.session, "", "rac3-60-1", 8));
        party.add(member.session);
        party.admit(member.session);
        int revision = host.revision(party);
        host.bind(1);
        member.bind(1);
        other.bind(1);
        byte[] voice = ByteBuffer.allocate(358).putInt(revision).putInt(8).put((byte) 7).array();
        host.send(host.seal(1, 1, Arrays.copyOf(voice, 359)));
        Assertions.assertNull(udp.readOutbound());
        for (int i = 1; i <= 30; i++) {
            byte[] wire = host.seal(1, i, voice);
            host.send(wire);
            Assertions.assertArrayEquals(ByteBuffer.allocate(362).putInt(host.id).put(voice).array(), member.read(1));
            host.send(wire);
            Assertions.assertNull(udp.readOutbound());
        }
        host.send(host.seal(1, 31, voice));
        Assertions.assertNull(udp.readOutbound());
        now += 1_000_000_000L;
        host.session.getAccess().setVoiceMuted(true);
        host.send(host.seal(1, 32, voice));
        Assertions.assertArrayEquals(new byte[]{2}, host.read(3));
        Assertions.assertNull(udp.readOutbound());
        host.session.getAccess().setVoiceMuted(false);
        party.publishRoster();
        host.send(host.seal(1, 33, voice));
        Assertions.assertNull(udp.readOutbound());
    }

    @Test
    @DisplayName("Each listener needs its own live binding")
    void testListenerBinding() throws Exception {
        SecurePeer host = new SecurePeer();
        SecurePeer member = new SecurePeer();
        SecurePeer other = new SecurePeer();
        Party party = new Party("ABC", host.session, "", "rac3-60-1", 8);
        for (SecurePeer peer : List.of(member, other)) {
            peer.session.setParty(party);
            party.add(peer.session);
            party.admit(peer.session);
        }
        int revision = host.revision(party);
        byte[] audio = ByteBuffer.allocate(9).putInt(revision).putInt(1).put((byte) 7).array();
        byte[] expected = ByteBuffer.allocate(13).putInt(host.id).put(audio).array();
        host.bind(1);
        member.bind(1);
        other.bind(1);
        host.send(host.seal(1, 1, audio));
        Assertions.assertArrayEquals(expected, member.read(1));
        Assertions.assertArrayEquals(expected, other.read(1));
        Assertions.assertNull(udp.readOutbound());

        // A local opt-out takes effect even immediately after binding.
        other.send(other.seal(0, 2, new byte[]{0}));
        Assertions.assertEquals(2, ByteBuffer.wrap(other.read(0)).getLong());
        host.send(host.seal(1, 2, audio));
        Assertions.assertArrayEquals(expected, member.read(1));
        Assertions.assertNull(udp.readOutbound());

        now += 6_000_000_000L;
        host.bind(2);
        host.send(host.seal(1, 3, audio));
        Assertions.assertNull(udp.readOutbound());
        other.bind(3);
        host.send(host.seal(1, 4, audio));
        Assertions.assertArrayEquals(expected, other.read(1));
        Assertions.assertNull(udp.readOutbound());
    }

    @Test
    @DisplayName("A team switch or mixed console changes the audience")
    void testTeamSwitch() throws Exception {
        SecurePeer host = new SecurePeer();
        SecurePeer member = new SecurePeer();
        member.session.getClient().setPlayers(2);
        Party party = new Party("ABC", host.session, "", "rac3-60-1", 8);
        host.session.setParty(party);
        member.session.setParty(party);
        party.add(member.session);
        party.admit(member.session);
        party.setState(MatchState.STARTED, false);
        host.tcp.readOutbound();
        member.tcp.readOutbound();
        host.bind(1);
        member.bind(1);
        int previous = 0;
        for (int step = 1; step <= 4; step++) {
            byte[] settings = RoomSettings.create(step, 41, 0, 0, -1, 1, -1, 1);

            // Each step moves another seat to the other side.
            if (step >= 2) RoomSettings.setSide(settings, 2, 1);
            // The member's second player follows.
            if (step >= 3) RoomSettings.setSide(settings, 4, 1);
            // Then the host joins them, and all share a side again.
            if (step == 4) RoomSettings.setSide(settings, 0, 1);

            RoomSettings.send(party, host.session, settings);
            host.tcp.readOutbound();
            OutgoingPacket audience = host.tcp.readOutbound();
            int revision = ByteBuffer.wrap(audience.toByteArray()).getInt(1);
            host.send(host.seal(1, step * 2L, ByteBuffer.allocate(10).putInt(previous).array()));
            Assertions.assertNull(udp.readOutbound());
            host.send(host.seal(1, step * 2L + 1, ByteBuffer.allocate(10).putInt(revision).array()));

            // Audio passes only while every seat shares one side.
            if (step == 1 || step == 4) Assertions.assertEquals(host.id, ByteBuffer.wrap(member.read(1)).getInt());
            Assertions.assertNull(udp.readOutbound());
            previous = revision;
        }
    }
}
