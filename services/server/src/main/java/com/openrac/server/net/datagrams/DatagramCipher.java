package com.openrac.server.net.datagrams;

import io.netty.buffer.ByteBuf;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.server.system.constants.DatagramConstants;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The two keys of one encrypted link. Each datagram's kind and number make its nonce, so a key is
 * never used twice with the same one. Decrypting shares nothing, so any loop may do it. Encrypting
 * reuses its cipher and nonce, so the owning link's lock guards it.
 */

final class DatagramCipher {
    private static final String TRANSFORMATION = "ChaCha20-Poly1305";
    private static final String KEY_ALGORITHM = "ChaCha20";

    private static final SecureRandom random = new SecureRandom();

    private final SecretKeySpec incoming = createKey();
    private final SecretKeySpec outgoing = createKey();

    private final ByteBuffer nonce = ByteBuffer.allocate(DatagramConstants.NONCE_BYTES);
    private Cipher encryption; // Built on first use, and again after a failure.

    /**
     * Creates a random key.
     * @return The new key.
     */

    private static SecretKeySpec createKey() {
        byte[] bytes = new byte[DatagramConstants.KEY_BYTES];
        random.nextBytes(bytes);

        SecretKeySpec key = new SecretKeySpec(bytes, KEY_ALGORITHM);

        // The key keeps its own copy.
        Arrays.fill(bytes, (byte) 0);

        return key;
    }

    /**
     * Decrypts a datagram's body and checks its tag.
     * @param header The datagram's header.
     * @param wire The whole datagram.
     * @param body Receives the plain body at its writer index.
     * @return Whether the body is authentic and whole.
     */

    boolean decrypt(SecureHeader header, ByteBuf wire, ByteBuf body) {
        int start = wire.readerIndex();
        int length = wire.readableBytes() - NetworkConstants.SECURE_DATAGRAM_OVERHEAD;

        try {
            Cipher decryption = Cipher.getInstance(TRANSFORMATION);

            decryption.init(Cipher.DECRYPT_MODE, incoming,
                    new IvParameterSpec(fill(ByteBuffer.allocate(DatagramConstants.NONCE_BYTES), header.kind(), header.sequence())));
            decryption.updateAAD(wire.nioBuffer(start, NetworkConstants.SECURE_DATAGRAM_HEADER));

            int count = decryption.doFinal(
                    wire.nioBuffer(start + NetworkConstants.SECURE_DATAGRAM_HEADER, wire.readableBytes() - NetworkConstants.SECURE_DATAGRAM_HEADER),
                    body.nioBuffer(body.writerIndex(), length));

            // The cipher hands back every byte or none.
            if (count != length) return false;

            body.writerIndex(body.writerIndex() + length);
            return true;
        } catch (GeneralSecurityException invalid) {
            // An invalid tag cannot be attributed to the claimed sender.
            return false;
        }
    }

    /**
     * Encrypts a body behind the header already in the buffer.
     * @param header The datagram's header.
     * @param body The plain body.
     * @param wire The datagram being built, with room for the body and its tag.
     * @return Whether the datagram is complete.
     */

    boolean encrypt(SecureHeader header, ByteBuf body, ByteBuf wire) {
        int length = body.readableBytes() + NetworkConstants.SECURE_DATAGRAM_TAG;

        try {
            // Asking for the cipher again would cost more than reusing it.
            if (encryption == null) encryption = Cipher.getInstance(TRANSFORMATION);

            encryption.init(Cipher.ENCRYPT_MODE, outgoing, new IvParameterSpec(fill(nonce, header.kind(), header.sequence())));
            encryption.updateAAD(wire.nioBuffer(0, NetworkConstants.SECURE_DATAGRAM_HEADER));

            int count = encryption.doFinal(body.nioBuffer(), wire.nioBuffer(NetworkConstants.SECURE_DATAGRAM_HEADER, length));

            // A short write leaves no tag to check.
            if (count != length) return false;

            wire.writerIndex(NetworkConstants.SECURE_DATAGRAM_HEADER + count);
            return true;
        } catch (GeneralSecurityException failed) {
            encryption = null;
            return false;
        }
    }

    /**
     * Writes the nonce of one datagram.
     * @param nonce The buffer to write it in.
     * @param kind The datagram's kind.
     * @param sequence Its number.
     * @return The nonce's bytes.
     */

    private static byte[] fill(ByteBuffer nonce, Opcodes.Datagram kind, long sequence) {
        return nonce.clear().putInt(kind.ordinal()).putLong(sequence).array();
    }

    /**
     * @return The key the client encrypts with.
     */

    byte[] getIncomingKey() {
        return incoming.getEncoded();
    }

    /**
     * @return The key the server encrypts with.
     */

    byte[] getOutgoingKey() {
        return outgoing.getEncoded();
    }
}
