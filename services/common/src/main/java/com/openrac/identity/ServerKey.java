package com.openrac.identity;

import io.netty.channel.Channel;
import io.netty.handler.ssl.SslHandler;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.Signature;

/**
 * The identity shared with the TLS service. Install one before accepting clients.
 */

public interface ServerKey {
    /**
     * @return The raw Ed25519 public key as lower-case hex.
     */

    String publicKey();

    /**
     * Signs an identity protocol record.
     * @param bytes Domain-separated message.
     * @return The Ed25519 signature as hex.
     */

    String sign(byte[] bytes);

    /**
     * @param channel The client connection.
     * @return Whether TLS authenticated the server on this connection.
     */

    default boolean secure(Channel channel) {
        SslHandler tls = channel.pipeline().get(SslHandler.class);

        return tls != null && tls.handshakeFuture().isSuccess();
    }

    /**
     * Adapter for a JDK Ed25519 key pair.
     * @param pair The TLS service's signing identity.
     */

    record Jdk(KeyPair pair) implements ServerKey {
        /**
         * @return The raw key at the end of SubjectPublicKeyInfo.
         */

        @Override
        public String publicKey() {
            byte[] encoded = pair.getPublic().getEncoded();

            return PlayerKeys.hex.formatHex(encoded, encoded.length - 32, encoded.length);
        }

        /**
         * @param bytes The message to sign.
         * @return The signature as hex.
         */

        @Override
        public String sign(byte[] bytes) {
            try {
                Signature signer = Signature.getInstance("Ed25519");

                signer.initSign(pair.getPrivate());
                signer.update(bytes);

                return PlayerKeys.hex.formatHex(signer.sign());
            } catch (GeneralSecurityException exception) {
                throw new IllegalStateException(exception);
            }
        }
    }
}
