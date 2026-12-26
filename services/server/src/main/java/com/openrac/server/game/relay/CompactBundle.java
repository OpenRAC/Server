package com.openrac.server.game.relay;

import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.system.constants.NetworkConstants;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * The short form of a {@link StateBundle}. It names players by their seat and numbers by their low
 * bits, so only a party can tell which ones it means.
 * @param generation The low bits of the generation its acks are for.
 * @param wanted A bit for each seat whose movement is to come at the full rate.
 * @param acks What the client handled, by seat.
 * @param samples The samples, oldest first.
 */

public record CompactBundle(int generation, int wanted, List<Ack> acks, List<Sample> samples) {
    /**
     * Reads a client's bundle, all of it or nothing.
     * @param body A decrypted datagram.
     * @return The bundle, or null when it is malformed.
     */

    public static CompactBundle read(byte[] body) {
        ByteBuffer buffer = ByteBuffer.wrap(body);

        // Half a bundle could confirm something by accident.
        if (body.length < NetworkConstants.COMPACT_UP_HEADER || body.length > NetworkConstants.MAX_BUNDLE_BYTES
                || buffer.getInt() != 0 || !isCompact(body)) return null;

        buffer.position(Integer.BYTES + 1);

        int generation = Byte.toUnsignedInt(buffer.get());
        int wanted = buffer.getInt();
        int acked = buffer.getInt();

        // No party has more seats, and each ack has its place.
        if (acked >>> NetworkConstants.MAX_BUNDLE_ACKS != 0 || buffer.remaining() < Integer.bitCount(acked) * Short.BYTES) return null;

        List<Ack> acks = new ArrayList<>();
        List<Sample> samples = new ArrayList<>();

        for (int seats = acked; seats != 0; seats &= seats - 1)
            acks.add(new Ack(Integer.numberOfTrailingZeros(seats), Short.toUnsignedInt(buffer.getShort())));

        while (buffer.hasRemaining()) {
            // Tiny samples must still fit the sender's repeat window.
            if (samples.size() == NetworkConstants.MAX_BUNDLE_SAMPLES) return null;

            Sample sample = readSample(buffer);

            // One that is cut short spoils the rest.
            if (sample == null) return null;

            samples.add(sample);
        }

        // Acks alone are no bundle.
        return samples.isEmpty() ? null : new CompactBundle(generation, wanted, acks, samples);
    }

    /**
     * @param buffer The rest of a bundle.
     * @return Its next sample, or null when that is malformed.
     */

    private static Sample readSample(ByteBuffer buffer) {
        // A length cut short ends no valid bundle.
        if (buffer.remaining() < Short.BYTES) return null;

        int length = Short.toUnsignedInt(buffer.getShort());

        // The channel is the last thing every sample has.
        if (length < NetworkConstants.COMPACT_STAMP + 2 || length > buffer.remaining()) return null;

        int seat = Byte.toUnsignedInt(buffer.get());
        int generation = Byte.toUnsignedInt(buffer.get());
        int sequence = Short.toUnsignedInt(buffer.getShort());
        int left = length - NetworkConstants.COMPACT_STAMP;
        byte[] data = new byte[left + 2];

        // Only room packets of the game's own class travel this way.
        data[0] = (byte) RelayKind.TYPED.ordinal();
        data[1] = buffer.get();
        data[2] = NetworkConstants.ROOM_CHANNEL_CLASS;
        buffer.get(data, 3, left - 1);

        return new Sample(seat, generation, sequence, data);
    }

    /**
     * Finds the number that ends with the given bits and is nearest to a known one.
     * @param known The known number.
     * @param low The low bits.
     * @param bits How many there are.
     * @return The number.
     */

    public static int resolve(int known, int low, int bits) {
        int unused = Integer.SIZE - bits;

        return known + (low - known << unused >> unused);
    }

    /**
     * @param body A decrypted datagram that starts with a bundle's zero.
     * @return Whether a client wrote it in the short form. The longer form has the number of acks there.
     */

    public static boolean isCompact(byte[] body) {
        return body.length > Integer.BYTES && Byte.toUnsignedInt(body[Integer.BYTES]) == NetworkConstants.COMPACT_UP;
    }

    /**
     * @param receipt What was handled of the recipient's own movement, or null for nothing yet.
     * @param samples The samples in their short form, oldest first of each source.
     * @return The body of a datagram for a client.
     */

    static byte[] serialize(StateBundle.Ack receipt, List<byte[]> samples) {
        int length = NetworkConstants.COMPACT_DOWN_HEADER;

        for (byte[] sample : samples) length += Short.BYTES + sample.length;

        ByteBuffer buffer = ByteBuffer.allocate(length).putInt(0).put((byte) NetworkConstants.COMPACT_DOWN);

        // Without an ack its place is empty.
        if (receipt == null) buffer.putInt(0);
        else buffer.put((byte) receipt.generation()).put((byte) 1).putShort((short) receipt.sequence());

        for (byte[] sample : samples) buffer.putShort((short) sample.length).put(sample);

        return buffer.array();
    }

    /**
     * @param seat The seat whose movement was handled.
     * @param sequence The low bits of the last sample's sequence.
     */

    public record Ack(int seat, int sequence) {}

    /**
     * @param seat The seat it is for, or {@link NetworkConstants#COMPACT_EVERYBODY}.
     * @param generation The low bits of its generation.
     * @param sequence The low bits of its sequence.
     * @param data The relay payload.
     */

    public record Sample(int seat, int generation, int sequence, byte[] data) {}
}
