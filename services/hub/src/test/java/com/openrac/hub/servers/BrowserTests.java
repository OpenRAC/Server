package com.openrac.hub.servers;

import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.model.ServerDetails;
import io.netty.channel.DefaultChannelId;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.BufferUnderflowException;

/** A legacy and extended watch see the same counts, with metadata only on the opted-in stream. */
class BrowserTests {
    private InputBuffer update(EmbeddedChannel channel, GameServer game) {
        OutgoingPacket packet = channel.readOutbound();
        InputBuffer in = new InputBuffer(packet.toByteArray());
        Assertions.assertEquals(Packets.SERVERS.ordinal(), in.readUnsignedByte());
        Assertions.assertEquals(Opcodes.Servers.CHANGED.ordinal(), in.readUnsignedByte());
        Assertions.assertEquals(game.getId(), in.readInt());
        Assertions.assertEquals(9, in.readInt());
        Assertions.assertEquals(3, in.readInt());
        return in;
    }

    @Test
    void testExtendedWatch() {
        EmbeddedChannel link = new EmbeddedChannel(DefaultChannelId.newInstance());
        EmbeddedChannel legacy = new EmbeddedChannel(DefaultChannelId.newInstance());
        EmbeddedChannel browser = new EmbeddedChannel(DefaultChannelId.newInstance());
        GameServer game = ServerController.add(link, "EU", "Home", "host", 7770, 4, 100);
        try {
            ServerController.watch(legacy);
            ServerController.watch(browser, true);
            legacy.outboundMessages().clear();
            browser.outboundMessages().clear();
            ServerDetails sample = new ServerDetails("All welcome", 150, 7, 5, 2);
            ServerController.status(game, 9, 3, 200, sample);
            Assertions.assertEquals(0, update(legacy, game).size());
            Assertions.assertEquals(sample, ServerDetails.read(update(browser, game)));
            ServerController.status(game, 9, 3, 300, sample);
            Assertions.assertNull(browser.readOutbound());
            ServerController.status(game, 9, 3, 400, new ServerDetails("All welcome", 150, 7, 5, 1));
            Assertions.assertEquals(1, ServerDetails.read(update(browser, game)).admins());
            Assertions.assertNull(legacy.readOutbound());
            Assertions.assertThrows(BufferUnderflowException.class, () -> ServerDetails.read(new InputBuffer(new byte[]{0, 4, 0})));
        } finally {
            ServerController.remove(game);
            link.finishAndReleaseAll();
            legacy.finishAndReleaseAll();
            browser.finishAndReleaseAll();
        }
    }
}
