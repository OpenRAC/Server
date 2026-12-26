package com.openrac.server.game.room;

import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.server.system.constants.MessageConstants;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * One complete send of an online game, excluding its kind and optional send flags. The envelope is
 * big endian, the original console data is little endian. Inspect without moving any cursor.
 * @param kind What the send is. A typed room packet reads as a plain one.
 * @param body The bytes after the kind and the flags.
 */

public record GameMessage(RelayKind kind, ByteBuffer body) {
    /**
     * Takes a send apart. A typed send is a room packet with one flag byte in front.
     * @param data The raw send, kind byte first.
     * @param width The number of client slots in the party.
     * @return The message, or null when no online game sends it.
     */

    public static GameMessage open(byte[] data, int width) {
        // The console never links fewer than one or more than 24 clients.
        if (data.length == 0 || width < 1 || width > MessageConstants.MAX_CLIENTS) return null;

        RelayKind kind = RelayKind.get(Byte.toUnsignedInt(data[0]));
        int start = 1;

        // A typed packet is a room packet with a flag byte.
        if (kind == RelayKind.TYPED) {
            // A flag byte is required and only some bits are defined.
            if (data.length < 2 || (data[1] & MessageConstants.UNDEFINED_SEND_FLAGS) != 0) return null;

            kind = RelayKind.ROOM_PACKET;
            start++;
        }

        return new GameMessage(kind, ByteBuffer.wrap(data, start, data.length - start).slice().order(ByteOrder.LITTLE_ENDIAN));
    }

    /**
     * @param offset The body offset.
     * @return The unsigned byte at the offset.
     */

    public int getByte(int offset) {
        return Byte.toUnsignedInt(body.get(offset));
    }

    /**
     * @param offset The body offset.
     * @return The unsigned little endian short at the offset.
     */

    public int getShort(int offset) {
        return Short.toUnsignedInt(body.getShort(offset));
    }

    /**
     * @param offset The body offset.
     * @return The little endian int at the offset.
     */

    public int getInt(int offset) {
        return body.getInt(offset);
    }

    /**
     * @param offset The body offset.
     * @return The little endian float at the offset.
     */

    public float getFloat(int offset) {
        return body.getFloat(offset);
    }

    /**
     * @param offset The body offset.
     * @return The int at the offset read as big endian, as the envelope writes it.
     */

    public int getNetworkInt(int offset) {
        return Integer.reverseBytes(getInt(offset));
    }

    /**
     * @return The body size in bytes.
     */

    public int getSize() {
        return body.limit();
    }

    /**
     * Checks that a run of floats holds no NaN or infinity.
     * @param offset The body offset of the first float.
     * @param count The number of floats.
     * @return Whether every float is finite.
     */

    public boolean isFinite(int offset, int count) {
        for (int i = 0; i < count; i++)
            // One broken coordinate would spread through a game's physics.
            if (!Float.isFinite(body.getFloat(offset + Float.BYTES * i))) return false;

        return true;
    }

    /**
     * Tells whether a fixed size text field holds a zero byte.
     * @param offset The body offset of the field.
     * @param length The field size in bytes.
     * @return Whether the field is terminated.
     */

    public boolean isTerminated(int offset, int length) {
        for (int i = 0; i < length; i++)
            // The console reads text up to its first zero.
            if (getByte(offset + i) == 0) return true;

        return false;
    }
}
