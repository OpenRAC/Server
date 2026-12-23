package com.openrac.server.party;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.TimePacket;
import com.openrac.server.Session;
import com.openrac.utils.Clock;

import java.util.ArrayList;
import java.util.List;

/** Checks the negotiated TIME suffix against an actual party with an unrelated lobby player. */
class ScorePingsTests {
    private final List<Session> users = new ArrayList<>();

    private Session user() {
        Session session = new Session(new EmbeddedChannel(), "user", true, false, true);
        session.setClient(1, "", DiscRegion.PAL, 8);
        session.enableChat(false);
        session.setExtensions(NetworkConstants.EXT_FILTERS | NetworkConstants.EXT_SCORE_PING);
        users.add(session);
        return session;
    }

    @AfterEach
    void close() {
        for (Session member : users.reversed()) {
            PartyController.leave(member);
            PartyController.dropped(member, Clock.now());
            ((EmbeddedChannel) member.getChannel()).finishAndReleaseAll();
        }
    }

    private InputBuffer samples(Session session, long now) {
        TimePacket packet = new TimePacket(1, now);
        packet.writeLong(42);
        ScorePings.append(session, packet, now);
        InputBuffer data = new InputBuffer(packet.toByteArray());
        data.readUnsignedByte();
        Assertions.assertEquals(1, data.readLong());
        Assertions.assertEquals(now, data.readLong());
        Assertions.assertEquals(42, data.readLong());
        return data;
    }

    @Test
    void partySamplesRequireBothExtensionsAndExpire() {
        Session host = user(), guest = user(), other = user();
        PartyController.create(host, "", "rac3-60-1", 1, 4);
        PartyController.join(guest, host.getParty().getCode(), "rac3-60-1", 1);
        guest.setExtensions(NetworkConstants.EXT_FILTERS);
        host.latency.echo(host.latency.challenge(100), 151);
        Assertions.assertEquals(0, samples(guest, 200).size());
        Assertions.assertEquals(0, samples(other, 200).size());
        InputBuffer data = samples(host, 200);
        Assertions.assertEquals(2, data.readUnsignedByte());
        Assertions.assertEquals(host.getId(), data.readInt());
        Assertions.assertEquals(51, data.readUnsignedShort());
        Assertions.assertEquals(guest.getId(), data.readInt());
        Assertions.assertEquals(65535, data.readUnsignedShort());
        Assertions.assertEquals(0, data.size());
        data = samples(host, 15152);
        data.readUnsignedByte();
        data.readInt();
        Assertions.assertEquals(65535, data.readUnsignedShort());
        guest.setExtensions(NetworkConstants.EXT_SCORE_PING);
        Assertions.assertEquals(0, samples(guest, 200).size());
    }
}
