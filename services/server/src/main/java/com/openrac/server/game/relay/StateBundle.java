package com.openrac.server.game.relay;

import com.openrac.common.system.constants.NetworkConstants;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Several movement samples in one datagram: the new one and those the other side has not confirmed
 * yet, with what this side has handled. It starts with a zero, which is never a generation.
 * @param acks What the sender of the bundle has handled.
 * @param samples The stamped samples, oldest first.
 */

public record StateBundle(List<Ack> acks, List<Sample> samples) {
    /**
     * Reads a bundle, all of it or nothing.
     * @param body A decrypted datagram that starts with the bundle's zero.
     * @return The bundle, or null when it is malformed.
     */

    public static StateBundle read(byte[] body) {
        ByteBuffer buffer = ByteBuffer.wrap(body);

        // Even an empty bundle has its zero and a count.
        if (body.length < NetworkConstants.BUNDLE_HEADER || body.length > NetworkConstants.MAX_BUNDLE_BYTES || buffer.getInt() != 0) return null;

        int count = Byte.toUnsignedInt(buffer.get());

        // A party never has more sources than this.
        if (count > NetworkConstants.MAX_BUNDLE_ACKS || buffer.remaining() < count * NetworkConstants.ACK_LENGTH) return null;

        List<Ack> acks = new ArrayList<>(count);
        List<Sample> samples = new ArrayList<>();

        for (int i = 0; i < count; i++) acks.add(new Ack(buffer.getInt(), buffer.getInt(), buffer.getInt()));

        while (buffer.hasRemaining()) {
            // Tiny samples must still fit the sender's repeat window.
            if (samples.size() == NetworkConstants.MAX_BUNDLE_SAMPLES) return null;

            // A length cut short ends no valid bundle.
            if (buffer.remaining() < Short.BYTES) return null;

            int length = Short.toUnsignedInt(buffer.getShort());

            // A sample is its stamp and at least one byte.
            if (length <= NetworkConstants.STATE_HEADER || length > buffer.remaining()) return null;

            byte[] sample = new byte[length];
            buffer.get(sample);
            samples.add(new Sample(sample));
        }

        // Acks alone are no bundle.
        return samples.isEmpty() ? null : new StateBundle(acks, samples);
    }

    /**
     * Reads the movement of a console's bots, all of it or nothing. It is laid out like a bundle,
     * with no acks, a count no bundle has and each sample's bot in front of it.
     * @param body A body that starts with the bundle's zero.
     * @return The samples, oldest first, or null when it is malformed.
     */

    public static List<BotSample> readBots(byte[] body) {
        ByteBuffer buffer = ByteBuffer.wrap(body, NetworkConstants.BUNDLE_HEADER, body.length - NetworkConstants.BUNDLE_HEADER);
        List<BotSample> samples = new ArrayList<>();

        while (buffer.hasRemaining()) {
            // A length and a bot cut short end no valid body.
            if (buffer.remaining() < Short.BYTES + Integer.BYTES) return null;

            int length = Short.toUnsignedInt(buffer.getShort());
            int bot = buffer.getInt();

            // A sample is its stamp and at least one byte.
            if (length <= NetworkConstants.STATE_HEADER || length > buffer.remaining()) return null;

            byte[] sample = new byte[length];
            buffer.get(sample);
            samples.add(new BotSample(bot, new Sample(sample)));
        }

        return samples;
    }

    /**
     * @param body A body of stamped movement.
     * @return Whether it starts with the bundle's zero, as no generation is zero.
     */

    public static boolean isBundle(byte[] body) {
        return body.length > Integer.BYTES && ByteBuffer.wrap(body).getInt() == 0;
    }

    /**
     * @param body A body that starts with the bundle's zero.
     * @return Whether it holds the movement of the sender's bots.
     */

    public static boolean isOfBots(byte[] body) {
        return body.length > NetworkConstants.BUNDLE_HEADER && body.length <= NetworkConstants.MAX_BUNDLE_BYTES
                && Byte.toUnsignedInt(body[Integer.BYTES]) == NetworkConstants.BOT_BUNDLE;
    }

    /**
     * Writes a bundle of acks alone, which tells a console what of its bots' movement was handled.
     * @param acks The newest ack of each bot.
     * @return The datagram's body.
     */

    public static byte[] serialize(Collection<Ack> acks) {
        ByteBuffer buffer = ByteBuffer.allocate(NetworkConstants.BUNDLE_HEADER + acks.size() * NetworkConstants.ACK_LENGTH).putInt(0).put((byte) acks.size());

        for (Ack ack : acks) buffer.putInt(ack.source()).putInt(ack.generation()).putInt(ack.sequence());

        return buffer.array();
    }

    /**
     * @param receipt Whether the bundle carries an ack.
     * @return The bytes of a bundle before its samples.
     */

    static int getOverhead(boolean receipt) {
        return NetworkConstants.BUNDLE_HEADER + (receipt ? NetworkConstants.ACK_LENGTH : 0);
    }

    /**
     * Writes a bundle for one recipient.
     * @param receipt What was handled of the recipient's own movement, or null for nothing yet.
     * @param bodies The stamped samples, oldest first.
     * @return The datagram's body.
     */

    static byte[] serialize(Ack receipt, List<byte[]> bodies) {
        int length = getOverhead(receipt != null);

        for (byte[] body : bodies) length += Short.BYTES + body.length;

        ByteBuffer buffer = ByteBuffer.allocate(length).putInt(0).put((byte) (receipt == null ? 0 : 1));

        // Nothing was handled before the recipient's first sample.
        if (receipt != null) buffer.putInt(receipt.source()).putInt(receipt.generation()).putInt(receipt.sequence());

        for (byte[] body : bodies) buffer.putShort((short) body.length).put(body);

        return buffer.array();
    }

    /**
     * Says that a sample and everything of that source before it was handled.
     * @param source The session the samples come from, 0 for the reader of the ack itself.
     * @param generation The sample's movement generation.
     * @param sequence The sample's movement sequence.
     */

    public record Ack(int source, int generation, int sequence) {}

    /**
     * One stamped sample as it came.
     * @param body The generation, the sequence, the target and the frame.
     */

    public record Sample(byte[] body) {
        /**
         * @return The movement generation the client stamped.
         */

        public int getGeneration() {
            return ByteBuffer.wrap(body).getInt();
        }

        /**
         * @return The movement sequence the client stamped.
         */

        public int getSequence() {
            return ByteBuffer.wrap(body).getInt(Integer.BYTES);
        }
    }

    /**
     * One stamped sample of a bot, as its owner's console passed it on.
     * @param bot The bot's session id.
     * @param sample The sample.
     */

    public record BotSample(int bot, Sample sample) {}
}
