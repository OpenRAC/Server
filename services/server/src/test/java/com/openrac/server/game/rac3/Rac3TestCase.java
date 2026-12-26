package com.openrac.server.game.rac3;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;

import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * A host and a console with two players, and the sends the relay's tests give them.
 */

abstract class Rac3TestCase {
    protected final Session host = new Session(new EmbeddedChannel(), "host", false, true, true);
    protected final Session pair = new Session(new EmbeddedChannel(), "pair", false, true, true);

    /**
     * Release the embedded channels.
     */

    @AfterEach
    void finish() {
        ((EmbeddedChannel) host.getChannel()).finishAndReleaseAll();
        ((EmbeddedChannel) pair.getChannel()).finishAndReleaseAll();
    }

    /**
     * Builds a party of the host and the two player pair console.
     *
     * @param width The number of client slots.
     * @return The party with both members admitted.
     */

    protected Party room(int width) {
        host.getClient().setPlayers(1);
        pair.getClient().setPlayers(2);
        Party party = new Party("ABC", host, "", "rac3-60-1", width);
        party.add(pair);
        party.admit(pair);
        return party;
    }

    /**
     * Builds a settings object for map 41 with three seated players.
     *
     * @param revision The settings revision.
     * @return The raw settings send.
     */

    protected static byte[] snapshot(int revision) {
        ByteBuffer b = ByteBuffer.allocate(441);
        b.put((byte) 2).putInt(1).putInt(1).putInt(-1).putInt(0);
        b.putInt(437, revision);
        b.order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(397, (short) 41);
        for (int i = 0; i < 8; i++) b.putShort(241 + i * 2, (short) -1);
        b.putShort(241, (short) 0).putShort(245, (short) 1).putShort(249, (short) 1);
        return b.array();
    }

    /**
     * Builds a unit message with the given header fields.
     *
     * @param length The body size.
     * @param client The sending client index.
     * @param op The op code.
     * @param uid The unit id.
     * @param arg The op argument.
     * @return The raw application send.
     */

    protected static byte[] unit(int length, int client, int op, int uid, int arg) {
        ByteBuffer unit = ByteBuffer.allocate(3 + length).order(ByteOrder.LITTLE_ENDIAN);
        unit.put((byte) 1).put((byte) 2).put((byte) 7).putInt(length).putInt(client).putInt(op).putInt(uid).putInt(0).putInt(arg);
        return unit.array();
    }
}
