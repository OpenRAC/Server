package com.openrac.server.game.session;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.controllers.GreetingController;
import com.openrac.server.game.moderation.Players;

/**
 * What a session tells its player about a mute.
 */

@DisplayName("Session")
class SessionTests {
    @Test
    @DisplayName("Only opted in clients receive the effective voice deadline and early lift")
    void testVoiceDeadlines() {
        Session target = Players.create("Guest", Players.PLAYER_KEY);
        EmbeddedChannel channel = (EmbeddedChannel)target.getChannel();
        target.getAccess().setVoiceMuted(true);
        Assertions.assertNull(channel.readOutbound());
        target.getClient().setExtensions(CapabilityConstants.EXT_ADMIN | CapabilityConstants.EXT_VOICE_MUTE);
        GreetingController.greet(target);
        OutgoingPacket hello = channel.readOutbound();
        Assertions.assertEquals(Packets.HELLO.ordinal(), hello.toByteArray()[0]);
        OutgoingPacket muted = channel.readOutbound();
        Assertions.assertArrayEquals(new byte[]{28, 11, -1, -1, -1, -1}, muted.toByteArray());
        target.getAccess().setVoiceMuted(false);
        OutgoingPacket lifted = channel.readOutbound();
        Assertions.assertArrayEquals(new byte[]{28, 11, 0, 0, 0, 0}, lifted.toByteArray());
        channel.finishAndReleaseAll();
    }
}
