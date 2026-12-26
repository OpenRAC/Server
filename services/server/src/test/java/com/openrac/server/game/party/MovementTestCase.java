package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;

import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.SecureTestCase;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Sends and reads movement as games do that repeat it, byte by byte.
 */

abstract class MovementTestCase extends SecureTestCase {
    protected static final int REPEATS = 5 | CapabilityConstants.EXT_STATE_REPEAT;

    /**
     * Sends samples as a client that repeats, confirming nothing.
     * @param peer The sending peer.
     * @param samples Its samples, oldest first.
     * @throws Exception When encryption fails.
     */

    protected void send(SecurePeer peer, byte[]... samples) throws Exception {
        peer.send(peer.seal(2, ++sealed, createBundle(new int[0], samples)));
    }

    /**
     * Sends one sample as an older client does.
     * @param peer The sending peer.
     * @param sample The sample.
     * @throws Exception When encryption fails.
     */

    protected void sendPlain(SecurePeer peer, byte[] sample) throws Exception {
        peer.send(peer.seal(2, ++sealed, sample));
    }

    /**
     * Confirms movement with a sample the rules refuse, which nobody else sees.
     * @param peer The confirming peer.
     * @param source Whose movement it got.
     * @param generation The last sample's generation.
     * @param sequence The last sample's sequence.
     * @throws Exception When encryption fails.
     */

    protected void confirm(SecurePeer peer, SecurePeer source, int generation, int sequence) throws Exception {
        peer.send(peer.seal(2, ++sealed, createBundle(new int[] {source.id, generation, sequence}, createMovement(generation, 1, peer.id))));
    }

    /**
     * @param generation The movement generation.
     * @param first The first sequence.
     * @param last The last sequence.
     * @param target The recipient's session id, or zero for all.
     * @return One sample per sequence.
     */

    protected static byte[][] createSamples(int generation, int first, int last, int target) {
        return IntStream.rangeClosed(first, last).mapToObj(sequence -> createMovement(generation, sequence, target)).toArray(byte[][]::new);
    }

    /**
     * @param generation The movement generation.
     * @param sequence The sequence.
     * @param peer The session id in the envelope.
     * @return A copy of a shot of the player in slot 0.
     */

    protected static byte[] createShot(int generation, int sequence, int peer) {
        return ByteBuffer.allocate(52).putInt(generation).putInt(sequence).putInt(peer)
                .put((byte) 10).put((byte) 0x50).put((byte) 2).put((byte) 14).array();
    }

    /**
     * @param generation The movement generation.
     * @param sequence The sequence.
     * @param peer The session id in the envelope.
     * @param target The slot that was hit.
     * @param shooter The slot that claims it.
     * @return A copy of a hit claim.
     */

    protected static byte[] createClaim(int generation, int sequence, int peer, int target, int shooter) {
        return ByteBuffer.allocate(68).putInt(generation).putInt(sequence).putInt(peer)
                .put((byte) 10).put((byte) 0x50).put((byte) 2).put((byte) 13).put((byte) target).put((byte) shooter).array();
    }

    /**
     * Writes a bundle byte by byte, independently of the server's own writer.
     * @param acks The acks, three numbers each.
     * @param samples The samples, oldest first.
     * @return The bundle.
     */

    protected static byte[] createBundle(int[] acks, byte[]... samples) {
        ByteBuffer buffer = ByteBuffer.allocate(5 + acks.length * 4 + Arrays.stream(samples).mapToInt(sample -> 2 + sample.length).sum());

        buffer.putInt(0).put((byte) (acks.length / 3));
        for (int value : acks) buffer.putInt(value);
        for (byte[] sample : samples) buffer.putShort((short) sample.length).put(sample);

        return buffer.array();
    }

    /**
     * Reads the next datagram a peer got as a bundle.
     * @param peer The peer.
     * @return The bundle.
     * @throws Exception When decryption fails.
     */

    protected static Bundle read(SecurePeer peer) throws Exception {
        byte[] body = peer.read(2);
        ByteBuffer buffer = ByteBuffer.wrap(body);

        Assertions.assertEquals(0, buffer.getInt());

        int[] ack = new int[buffer.get() * 3];

        for (int i = 0; i < ack.length; i++) ack[i] = buffer.getInt();

        List<byte[]> samples = new ArrayList<>();

        while (buffer.hasRemaining()) {
            byte[] sample = new byte[buffer.getShort()];
            buffer.get(sample);
            samples.add(sample);
        }

        return new Bundle(body.length, ack, samples);
    }

    /**
     * What a client reads from a bundle.
     * @param length The body's length.
     * @param ack The numbers of its acks.
     * @param samples The samples, oldest first.
     */

    protected record Bundle(int length, int[] ack, List<byte[]> samples) {
        /**
         * @return The samples' sequences.
         */

        int[] sequences() {
            return samples.stream().mapToInt(sample -> ByteBuffer.wrap(sample).getInt(4)).toArray();
        }
    }
}
