package com.openrac.server.game.rac3;

import org.junit.jupiter.api.Assertions;

import com.openrac.server.game.party.Party;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.session.Session;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * The match settings a rac3 host relays, as the server reads its map, mode, seats and sides.
 */

public final class RoomSettings {
    private static final int LENGTH = 441;
    private static final int SLOTS = 8;
    private static final int SIDES = 225;
    private static final int CLIENTS = 241;
    private static final int LEVEL = 397;
    private static final int MODE = 401;
    private static final int REVISION = 437;
    private static final int WIDE_CLIENTS = 453; // In the half with the slots past eight.
    private static final int WIDE_REVISION = 749;
    private static final int WIDE_SLOTS = 24;

    /**
     * @param revision The settings' number, one more for each change.
     * @param level The map.
     * @param mode The game mode.
     * @param clients The client in each seat, -1 for an empty one. Seats past them are empty.
     * @return The complete message, everybody on the same side.
     */

    public static byte[] create(int revision, int level, int mode, int... clients) {
        ByteBuffer settings = ByteBuffer.allocate(LENGTH);

        // The header and number are big-endian, the game's fields are not.
        settings.put((byte) 2).putInt(1).putInt(1).putInt(-1).putInt(0).putInt(REVISION, revision);
        settings.order(ByteOrder.LITTLE_ENDIAN).putShort(LEVEL, (short) level).putInt(MODE, mode);

        for (int i = 0; i < SLOTS; i++) settings.putShort(CLIENTS + i * Short.BYTES, (short) (i < clients.length ? clients[i] : -1));

        return settings.array();
    }

    /**
     * @param revision The number of the settings it belongs to.
     * @param clients The client in each seat of the room, the first eight included.
     * @return The half of a room of 24 that goes ahead of its settings.
     */

    public static byte[] createWide(int revision, int... clients) {
        ByteBuffer settings = ByteBuffer.allocate(WIDE_REVISION + Integer.BYTES).put((byte) 4).putInt(1).putInt(WIDE_REVISION, revision);

        settings.order(ByteOrder.LITTLE_ENDIAN);
        for (int i = SLOTS; i < WIDE_SLOTS; i++) settings.putShort(WIDE_CLIENTS + (i - SLOTS) * Short.BYTES, (short) (i < clients.length ? clients[i] : -1));

        return settings.array();
    }

    /**
     * Moves a seat to another side.
     * @param settings The message.
     * @param slot The seat.
     * @param side Its new side.
     */

    public static void setSide(byte[] settings, int slot, int side) {
        ByteBuffer.wrap(settings).order(ByteOrder.LITTLE_ENDIAN).putShort(SIDES + slot * Short.BYTES, (short) side);
    }

    /**
     * Relays settings to the whole party, which must take them.
     * @param party The party.
     * @param host Its host.
     * @param settings The message.
     */

    public static void send(Party party, Session host, byte[] settings) {
        Assertions.assertTrue(party.getRelay().relay(host, 0, new RelayFrame(host, settings), settings));
    }
}
