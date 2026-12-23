package com.openrac.common.utils.auth;

import io.netty.channel.Channel;
import io.netty.handler.ssl.SslHandler;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.HexFormat;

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
         * @return The raw public key in hex.
         */

        @Override
        public String publicKey() {
            return Ed25519Utils.toHex(pair.getPublic());
        }

        /**
         * @param bytes The message to sign.
         * @return The signature as hex.
         */

        @Override
        public String sign(byte[] bytes) {
            try {
                return HexFormat.of().formatHex(Ed25519Utils.sign(pair, bytes));
            } catch (GeneralSecurityException exception) {
                throw new IllegalStateException(exception);
            }
        }
    }
}
