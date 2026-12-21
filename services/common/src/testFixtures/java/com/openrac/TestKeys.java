package com.openrac;

import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;

import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.NamedParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Ed25519 fixtures for the embedded pipelines and Rust interoperability vectors.
 */

public record TestKeys(ServerKey key) implements ServerKey {
    /**
     * @return A new test signing key.
     * @throws GeneralSecurityException If Ed25519 is unavailable.
     */

    public static TestKeys create() throws GeneralSecurityException {
        return new TestKeys(new ServerKey.Jdk(KeyPairGenerator.getInstance("Ed25519").generateKeyPair()));
    }

    /**
     * @param seed Repeated fixture byte.
     * @param publicKey Public key exported by the Rust signer.
     * @return Its test-only JDK counterpart.
     * @throws GeneralSecurityException If Ed25519 is unavailable.
     */

    public static ServerKey fixture(int seed, String publicKey) throws GeneralSecurityException {
        byte[] bytes = new byte[32];
        KeyFactory factory = KeyFactory.getInstance("Ed25519");

        Arrays.fill(bytes, (byte) seed);
        return new ServerKey.Jdk(new KeyPair(factory.generatePublic(new X509EncodedKeySpec(HexFormat.of().parseHex("302a300506032b6570032100" + publicKey))),
                factory.generatePrivate(new EdECPrivateKeySpec(NamedParameterSpec.ED25519, bytes))));
    }

    /**
     * @param channel Test connection.
     * @return Whether this connection is embedded.
     */

    @Override
    public boolean secure(Channel channel) {
        return channel instanceof EmbeddedChannel;
    }

    /**
     * @return Raw public key.
     */

    @Override
    public String publicKey() {
        return key.publicKey();
    }

    /**
     * @param bytes Test record.
     * @return Signature.
     */

    @Override
    public String sign(byte[] bytes) {
        return key.sign(bytes);
    }

    /**
     * @param body Test record.
     * @param signer Its signer.
     * @return Signed text.
     */

    public static String sign(String body, ServerKey signer) {
        return body + ":" + signer.sign(body.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @param challenge Server challenge.
     * @param root Stable player key.
     * @param device Authorized key.
     * @param certificate Offline enrollment proof.
     * @param replace Consent to end a previous session.
     * @return An answer in the launcher format.
     */

    public static String answer(String challenge, String root, ServerKey device, String certificate, boolean replace) {
        // The launcher marks replacement consent as 1 or 0.
        String data = root + ":" + device.publicKey() + ":" + "a".repeat(64) + ":" + (replace ? "1" : "0");
        String body = "openrac-login-v1:" + challenge + ":" + data + ":" + PlayerKeys.hash(certificate);

        return data + ":" + device.sign(body.getBytes(StandardCharsets.UTF_8)) + ":" + certificate;
    }
}
