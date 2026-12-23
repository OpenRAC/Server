package com.openrac.common.utils;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * SHA-256, as keys, certificates and records are named by it.
 */

public final class HashUtils {

    private HashUtils() {}

    /**
     * @param bytes The exact bytes to digest.
     * @return Their SHA-256 digest.
     */

    public static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /**
     * @param bytes The exact bytes to digest.
     * @return Their SHA-256 digest in lower-case hex.
     */

    public static String toHex(byte[] bytes) {
        return HexFormat.of().formatHex(sha256(bytes));
    }

    /**
     * @param text The text to digest as UTF-8.
     * @return Its SHA-256 digest in lower-case hex.
     */

    public static String toHex(String text) {
        return toHex(text.getBytes(StandardCharsets.UTF_8));
    }
}
