package com.openrac.server.game.relay;

import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.common.system.constants.NetworkConstants;

/**
 * The payloads a game relays, with a tag of the test's own to tell them apart.
 */

public final class RelayPayloads {
    private static final int STREAM_ORDINAL = 0x1A; // Where channel 9's local player bit sits in a payload.

    /**
     * Builds a room packet on one of the game's channels.
     * @param channel The channel.
     * @param tag A byte that tells frames apart.
     * @return The relay payload.
     */

    public static byte[] createRoom(RoomChannel channel, int tag) {
        byte[] payload = new byte[0x30];

        payload[0] = (byte) RelayKind.ROOM_PACKET.ordinal();
        payload[1] = (byte) NetworkConstants.ROOM_CHANNEL_CLASS;
        payload[2] = (byte) channel.ordinal();
        payload[4] = (byte) tag;

        return payload;
    }

    /**
     * Builds a channel 9 movement frame of one of a console's two players.
     * @param player The local player, 0 or 1.
     * @param tag A byte that tells frames apart.
     * @return The relay payload.
     */

    public static byte[] createMovement(int player, int tag) {
        byte[] payload = createRoom(RoomChannel.PLAYER_STATE_STREAM, tag);

        payload[STREAM_ORDINAL] = (byte) (player << 1);

        return payload;
    }

    /**
     * Builds a typed channel 9 movement frame: the send flags sit between the kind and the class.
     * @param flags The game's send flags.
     * @param tag A byte that tells frames apart.
     * @return The relay payload.
     */

    public static byte[] createTypedMovement(int flags, int tag) {
        byte[] plain = createMovement(0, tag);
        byte[] payload = new byte[plain.length + 1];

        payload[0] = (byte) RelayKind.TYPED.ordinal();
        payload[1] = (byte) flags;
        System.arraycopy(plain, 1, payload, 2, plain.length - 1);

        return payload;
    }

    /**
     * Builds a payload of a relay kind with nothing after it but a tag.
     * @param kind The kind.
     * @param tag A byte that tells frames apart.
     * @return The relay payload.
     */

    public static byte[] create(RelayKind kind, int tag) {
        return new byte[] {(byte) kind.ordinal(), (byte) tag};
    }
}
