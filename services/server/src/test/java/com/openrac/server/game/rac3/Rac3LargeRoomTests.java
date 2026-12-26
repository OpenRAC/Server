package com.openrac.server.game.rac3;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * How rooms of more than sixteen name their players, and that smaller ones read the same bytes as
 * they always have.
 */

@DisplayName("Rac3 Large Room Tests")
class Rac3LargeRoomTests extends Rac3TestCase {
    private Rac3Relay guard;
    /**
     * Builds a shot.
     *
     * @param slot The byte that names the player.
     * @return The raw send.
     */

    private static byte[] shot(int slot) {
        byte[] shot = new byte[39];
        shot[0] = 1;
        shot[1] = 2;
        shot[2] = 14;
        shot[5] = (byte) slot;
        return shot;
    }

    /**
     * Builds a push.
     *
     * @param low The four bits the game has for the target.
     * @param slot The whole slot in the last byte.
     * @return The raw send.
     */

    private static byte[] push(int low, int slot) {
        byte[] push = new byte[19];
        push[0] = 1;
        push[1] = 2;
        push[2] = 15;
        push[16] = (byte) low;
        push[18] = (byte) slot;
        return push;
    }

    /**
     * Builds the second half of the settings.
     *
     * @param length The size of the send.
     * @return The raw send.
     */

    private static byte[] wide(int length) {
        byte[] wide = new byte[length];
        wide[0] = 4;
        wide[4] = 1;
        Arrays.fill(wide, 453, 485, (byte) -1);
        return wide;
    }

    /**
     * Fills a room up to client 17, whose only player has slot 18, and starts its match.
     *
     * @param party The party of the host and the pair.
     * @param map The map to play.
     * @return Client 17.
     */

    private Session fill(Party party, int map) {
        Session last = new Session(new EmbeddedChannel(), "last", false, true, true);

        guard = new Rac3Relay(party);

        // The host is client 0 and the pair's console client 1.
        for (int client = 2; client <= 17; client++) {
            last = new Session(new EmbeddedChannel(), "p" + client, false, true, true);
            last.getClient().setPlayers(1);
            party.add(last);
            party.admit(last);
        }

        Assertions.assertEquals(17, party.getSlot(last));

        byte[] wide = wide(753);

        ByteBuffer.wrap(wide).order(ByteOrder.LITTLE_ENDIAN).putShort(453 + 10 * 2, (short) 17);
        Assertions.assertTrue(guard.accept(host, 0, wide));

        byte[] settings = snapshot(0);

        ByteBuffer.wrap(settings).order(ByteOrder.LITTLE_ENDIAN).putShort(397, (short) map);
        Assertions.assertTrue(guard.accept(host, 0, settings));
        party.setState(MatchState.STARTED, false);

        return last;
    }

    @Test
    @DisplayName("Players past sixteen are told from those sixteen below them")
    void testFifthBit() {
        Session last = fill(room(24), 40);

        // Slot 2 is the pair's and slot 18 client 17's.
        Assertions.assertTrue(guard.accept(last, 0, shot(18)));
        Assertions.assertFalse(guard.accept(last, 0, shot(2)));
        Assertions.assertFalse(guard.accept(pair, 0, shot(18)));
        Assertions.assertTrue(guard.accept(pair, 0, shot(2)));
        Assertions.assertFalse(guard.accept(last, 0, shot(18 | 32)));

        // Its ids carry bit 23.
        byte[] unit = unit(52, 17, 0, 0x12800001, 0x109A);
        ByteBuffer.wrap(unit).order(ByteOrder.LITTLE_ENDIAN).putInt(51, -1);
        Assertions.assertTrue(guard.accept(last, 0, unit));
        ByteBuffer.wrap(unit).order(ByteOrder.LITTLE_ENDIAN).putInt(15, 0x12000001);
        Assertions.assertFalse(guard.accept(last, 0, unit));

        // A push names its target twice, and both must agree.
        Assertions.assertTrue(guard.accept(pair, 0, push(2, 18)));
        Assertions.assertFalse(guard.accept(pair, 0, push(3, 18)));
        Assertions.assertFalse(guard.accept(pair, 0, push(8, 24)));
    }

    @Test
    @DisplayName("Rooms of sixteen read the bytes as they always have")
    void testSixteen() {
        guard = new Rac3Relay(room(16));

        Assertions.assertFalse(guard.accept(host, 0, wide(753)));
        Assertions.assertTrue(guard.accept(host, 0, wide(741)));
        Assertions.assertTrue(guard.accept(host, 0, snapshot(0)));

        // Whatever an older game leaves in a push's last byte says nothing.
        Assertions.assertTrue(guard.accept(pair, 0, push(1, 0xcd)));
        Assertions.assertFalse(guard.accept(pair, 0, shot(18)));
        Assertions.assertTrue(guard.accept(pair, 0, shot(2)));

        // The game's own shots leave both bits clear.
        for (int bits : new int[] {16, 32, 48}) Assertions.assertFalse(guard.accept(pair, 0, shot(2 | bits)), "bits " + bits);
    }

    @Test
    @DisplayName("A player past sixteen creates its object under an id of its own client alone")
    void testPlayerObject() {
        Session last = fill(room(24), 40);
        ByteBuffer player = ByteBuffer.allocate(161).put((byte) 2).putInt(17 << 16 | 1).putInt(0).putInt(17).putInt(17).order(ByteOrder.LITTLE_ENDIAN);

        player.putInt(101, 18);

        // Client 1, client 18 and another type.
        for (int uid : new int[] {0x10000001, 0x20800001, 0x11800001}) {
            player.putInt(73, uid);
            Assertions.assertFalse(guard.accept(last, 0, player.array()), Integer.toHexString(uid));
        }

        player.putInt(73, 0x10800001);
        Assertions.assertFalse(guard.accept(pair, 0, player.array()));
        Assertions.assertTrue(guard.accept(last, 0, player.array()));
    }

    @Test
    @DisplayName("Every member of a group names the group's creator")
    void testGroup() {
        Session last = fill(room(24), 41);
        byte[] group = unit(32, 17, 3, 0x12800001, 2);
        ByteBuffer members = ByteBuffer.wrap(group).order(ByteOrder.LITTLE_ENDIAN);

        members.putInt(27, 0x12800002).putInt(31, 0x12800003);
        Assertions.assertTrue(guard.accept(last, 0, group));

        // Client 1's unit, and one with another marker.
        for (int member : new int[] {0x12000003, 0x11800003}) {
            members.putInt(31, member);
            Assertions.assertFalse(guard.accept(last, 0, group), Integer.toHexString(member));
        }
    }
}
