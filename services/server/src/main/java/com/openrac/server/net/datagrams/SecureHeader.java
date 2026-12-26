package com.openrac.server.net.datagrams;

import io.netty.buffer.ByteBuf;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.system.constants.CampaignConstants;
import com.openrac.common.system.constants.NetworkConstants;

/**
 * The clear part of an encrypted datagram, which the encryption also signs. It is read before any
 * session lookup or cryptographic work, so garbage costs nothing.
 * @param kind What the body carries.
 * @param session The session it claims to come from.
 * @param generation Which of the session's links it belongs to.
 * @param sequence Its number, counted per kind from 1.
 */

public record SecureHeader(Opcodes.Datagram kind, int session, int generation, long sequence) {

    /**
     * Reads a header without moving the buffer.
     * @param wire The whole datagram.
     * @return The header, or null when the size, magic, version, kind or sequence is wrong.
     */

    public static SecureHeader read(ByteBuf wire) {
        int size = wire.readableBytes();
        int start = wire.readerIndex();

        // Anything else is not one of ours.
        if (size < NetworkConstants.SECURE_DATAGRAM_OVERHEAD || size > NetworkConstants.MAX_DATAGRAM_LENGTH
                || wire.getInt(start) != NetworkConstants.SECURE_DATAGRAM_MAGIC || wire.getByte(start + 4) != NetworkConstants.SECURE_DATAGRAM_VERSION) return null;

        Opcodes.Datagram kind = Opcodes.Datagram.get(wire.getUnsignedByte(start + 5));
        long sequence = wire.getLong(start + 14);

        // Numbers start at one, and an unknown kind has no size.
        if (sequence <= 0 || kind == null || !isSized(kind, size - NetworkConstants.SECURE_DATAGRAM_OVERHEAD)) return null;

        return new SecureHeader(kind, wire.getInt(start + 6), wire.getInt(start + 10), sequence);
    }

    /**
     * Writes the header at the buffer's end.
     * @param wire The datagram being built.
     */

    void write(ByteBuf wire) {
        wire.writeInt(NetworkConstants.SECURE_DATAGRAM_MAGIC).writeByte(NetworkConstants.SECURE_DATAGRAM_VERSION).writeByte(kind.ordinal())
                .writeInt(session).writeInt(generation).writeLong(sequence);
    }

    /**
     * @param kind What a body carries.
     * @param length The body's length.
     * @return Whether a client sends such a body.
     */

    private static boolean isSized(Opcodes.Datagram kind, int length) {
        return switch (kind) {
            // One byte says whether the client listens.
            case BIND -> length == 1;

            // The relayed copy grows by the sender's id and must still fit.
            case VOICE -> length > NetworkConstants.VOICE_HEADER
                    && length + NetworkConstants.SECURE_DATAGRAM_OVERHEAD <= NetworkConstants.MAX_VOICE_DATAGRAM - Integer.BYTES;

            // A probe, or an envelope around at least a room packet's header.
            case STATE -> length == NetworkConstants.PROBE_LENGTH || length >= NetworkConstants.STATE_HEADER + Integer.BYTES;

            // One message of a campaign's input.
            case INPUT -> length >= CampaignConstants.MIN_INPUT_BYTES && length <= CampaignConstants.MAX_INPUT_BYTES;

            // Only the server sends status.
            case STATUS -> false;
        };
    }
}
