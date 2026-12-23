package com.openrac.api.utils.auth;

import com.openrac.api.system.constants.AuthConstants;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Makes and compares secrets.
 */

public final class Secrets {
    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private static final SecureRandom random = new SecureRandom();

    private Secrets() {}

    /**
     * @return A new token nobody can guess, safe inside a header or an address.
     */

    public static String createToken() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(createBytes(AuthConstants.TOKEN_BYTES));
    }

    /**
     * @param length How many.
     * @return Bytes nobody can guess.
     */

    public static byte[] createBytes(int length) {
        byte[] bytes = new byte[length];
        random.nextBytes(bytes);
        return bytes;
    }

    /**
     * @param bytes A secret.
     * @return It in capitals and digits, for people to type.
     */

    public static String toBase32(byte[] bytes) {
        StringBuilder output = new StringBuilder();
        int mask = BASE32_ALPHABET.length() - 1;
        int bits = 0;
        int buffer = 0;
        for (byte item : bytes) {
            buffer = buffer << Byte.SIZE | Byte.toUnsignedInt(item);
            bits += Byte.SIZE;
            while (bits >= AuthConstants.BASE32_BITS) {
                bits -= AuthConstants.BASE32_BITS;
                output.append(BASE32_ALPHABET.charAt(buffer >>> bits & mask));
            }
        }
        // The last character holds whatever bits are left.
        if (bits != 0) output.append(BASE32_ALPHABET.charAt(buffer << AuthConstants.BASE32_BITS - bits & mask));

        return output.toString();
    }

    /**
     * Takes as long for a near miss as for a wild guess.
     * @param left One secret.
     * @param right The other.
     * @return Whether they are the same.
     */

    public static boolean isEqual(String left, String right) {
        return MessageDigest.isEqual(left.getBytes(StandardCharsets.UTF_8), right.getBytes(StandardCharsets.UTF_8));
    }
}
