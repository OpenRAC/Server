package com.openrac.identity;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * The shared Ed25519 encoding for player records and server challenges.
 */

public final class PlayerKeys {
    private static final String ED25519_PREFIX = "302a300506032b6570032100";
    static final HexFormat hex = HexFormat.of();
    private static final Pattern key = Pattern.compile("[0-9a-f]{64}");

    /**
     * @param value Text to check.
     * @return Whether this is a canonical public key or SHA-256 digest.
     */

    public static boolean valid(String value) {
        return key.matcher(value).matches();
    }

    /**
     * @param message Protocol text.
     * @return Its SHA-256 digest in hex.
     */

    public static String hash(String message) {
        try {
            return hex.formatHex(MessageDigest.getInstance("SHA-256").digest(message.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /**
     * @param key The expected signer.
     * @param message Exact protocol bytes as text.
     * @param signature Ed25519 signature in hex.
     * @return Whether that key signed the message.
     */

    public static boolean verify(String key, String message, String signature) {
        return verify(key, message.getBytes(StandardCharsets.UTF_8), signature);
    }

    /** Verifies a domain-separated binary record without a text conversion. */
    public static boolean verify(String key, byte[] message, String signature) {
        // Reject malformed lengths before asking the provider to decode anything.
        if (!valid(key) || signature.length() != 128) return false;

        try {
            X509EncodedKeySpec spec = new X509EncodedKeySpec(hex.parseHex(ED25519_PREFIX + key));
            Signature verifier = Signature.getInstance("Ed25519");

            verifier.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(spec));
            verifier.update(message);

            return verifier.verify(hex.parseHex(signature));
        } catch (GeneralSecurityException | IllegalArgumentException exception) {
            return false;
        }
    }
}
