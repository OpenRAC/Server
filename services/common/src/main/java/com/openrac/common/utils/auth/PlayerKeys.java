package com.openrac.common.utils.auth;

import com.openrac.common.system.constants.IdentityConstants;
import com.openrac.common.utils.HashUtils;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * The shared Ed25519 encoding for player records and server challenges.
 */

public final class PlayerKeys {
    private static final Pattern key = Pattern.compile("[0-9a-f]{64}");

    private PlayerKeys() {}

    /**
     * @param message Protocol text.
     * @return Its SHA-256 digest in hex.
     */

    public static String hash(String message) {
        return HashUtils.toHex(message);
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

    /**
     * Verifies a domain-separated binary record without a text conversion.
     * @param key The expected signer.
     * @param message Exact protocol bytes.
     * @param signature Ed25519 signature in hex.
     * @return Whether that key signed the message.
     */

    public static boolean verify(String key, byte[] message, String signature) {
        // Reject malformed lengths before asking the provider to decode anything.
        if (!isValid(key) || signature.length() != IdentityConstants.SIGNATURE_LENGTH) return false;

        try {
            return Ed25519Utils.verify(Ed25519Utils.toPublicKey(key), message, HexFormat.of().parseHex(signature));
        } catch (GeneralSecurityException | IllegalArgumentException exception) {
            return false;
        }
    }

    /**
     * @param value Text to check.
     * @return Whether this is a canonical public key or SHA-256 digest.
     */

    public static boolean isValid(String value) {
        return key.matcher(value).matches();
    }
}
