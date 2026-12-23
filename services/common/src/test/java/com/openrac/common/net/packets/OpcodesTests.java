package com.openrac.common.net.packets;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.values.CardState;
import com.openrac.common.net.packets.values.ChatChannel;
import com.openrac.common.net.packets.values.ChatFormat;
import com.openrac.common.system.constants.CapabilityConstants;

/**
 * Checks that packets and opcodes keep the numbers released clients send and read.
 */

@DisplayName("Opcodes Tests")
class OpcodesTests {
    @Test
    @DisplayName("Packets keep their numbers")
    void testPackets() {
        Assertions.assertEquals(7, Packets.RELAY.ordinal());
        Assertions.assertEquals(8, Packets.REGIONS.ordinal());
        Assertions.assertEquals(9, Packets.REGISTER.ordinal());
        Assertions.assertEquals(26, Packets.ROOMS.ordinal());
        Assertions.assertEquals(27, Packets.WHISPER.ordinal());
    }

    @Test
    @DisplayName("Party opcodes keep their numbers")
    void testParty() {
        Assertions.assertEquals(9, Opcodes.Party.HOST_CHANGED.ordinal());
        Assertions.assertEquals(10, Opcodes.Party.RESUME.ordinal());
        Assertions.assertEquals(11, Opcodes.Party.KICK.ordinal());
        Assertions.assertEquals(12, Opcodes.Party.KICKED.ordinal());
        Assertions.assertEquals(13, Opcodes.Party.ADVERT.ordinal());
        Assertions.assertEquals(14, Opcodes.Party.SLOTS.ordinal());
        Assertions.assertEquals(15, Opcodes.Party.STATE.ordinal());
        Assertions.assertEquals(16, Opcodes.Party.LOADING.ordinal());
        Assertions.assertEquals(4, Opcodes.Error.NOT_HOST.ordinal());
    }

    @Test
    @DisplayName("Chat, room and invitation opcodes keep their numbers")
    void testChat() {
        Assertions.assertArrayEquals(new ChatChannel[] {ChatChannel.LOBBY, ChatChannel.PARTY, ChatChannel.TEAM},
                ChatChannel.values());
        Assertions.assertArrayEquals(new ChatFormat[] {ChatFormat.TEXT, ChatFormat.QUICK}, ChatFormat.values());
        Assertions.assertEquals(0, Opcodes.Whisper.GONE.ordinal());
        Assertions.assertEquals(3, Opcodes.RoomRequest.ECHO.ordinal());
        Assertions.assertEquals(2, CardState.VISIBLE.ordinal());
    }

    @Test
    @DisplayName("Match states, disc regions and the keep-alive bit keep their values")
    void testFields() {
        Assertions.assertEquals(1, MatchState.STARTED.ordinal());
        Assertions.assertEquals(2, DiscRegion.NTSC_U.ordinal());
        Assertions.assertEquals(4, CapabilityConstants.CLIENT_KEEPS_ALIVE);
    }
}
