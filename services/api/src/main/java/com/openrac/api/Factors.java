package com.openrac.api;

import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** RFC 6238 codes and authenticated at-rest protection for their recoverable seeds. */

final class Factors {
    private static final SecureRandom random = new SecureRandom();
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private final SecretKeySpec key;

    Factors(ServerKey identity) {
        // Domain separation keeps this key independent of link authentication.
        String signature = identity.sign("openrac-totp-storage-v1".getBytes(StandardCharsets.UTF_8));
        key = new SecretKeySpec(HexFormat.of().parseHex(PlayerKeys.hash(signature)), "AES");
    }

    static String token() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(random(32));
    }

    static byte[] random(int length) {
        byte[] bytes = new byte[length];
        random.nextBytes(bytes);
        return bytes;
    }

    static String base32(byte[] bytes) {
        StringBuilder output = new StringBuilder();
        int bits = 0;
        int buffer = 0;
        for (byte item : bytes) {
            buffer = buffer << 8 | Byte.toUnsignedInt(item);
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                output.append(ALPHABET.charAt((buffer >>> bits) & 31));
            }
        }
        if (bits != 0) output.append(ALPHABET.charAt((buffer << (5 - bits)) & 31));

        return output.toString();
    }

    static String code(byte[] seed, long step) {
        try {
            Mac hmac = Mac.getInstance("HmacSHA1");
            hmac.init(new SecretKeySpec(seed, "HmacSHA1"));
            byte[] digest = hmac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = digest[digest.length - 1] & 15;
            return String.format(Locale.ROOT, "%06d", (ByteBuffer.wrap(digest).getInt(offset) & Integer.MAX_VALUE) % 1_000_000);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException(failure);
        }
    }

    static boolean equal(String left, String right) {
        return MessageDigest.isEqual(left.getBytes(StandardCharsets.UTF_8), right.getBytes(StandardCharsets.UTF_8));
    }

    String seal(long id, byte[] seed) {
        byte[] nonce = random(12);
        byte[] encrypted = crypt(id, Cipher.ENCRYPT_MODE, nonce, seed);
        return Base64.getEncoder().encodeToString(ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array());
    }

    byte[] open(long id, String value) {
        ByteBuffer bytes = ByteBuffer.wrap(Base64.getDecoder().decode(value));
        byte[] nonce = new byte[12];
        bytes.get(nonce);
        byte[] encrypted = new byte[bytes.remaining()];
        bytes.get(encrypted);
        return crypt(id, Cipher.DECRYPT_MODE, nonce, encrypted);
    }

    /** Account binding prevents swapping two operators' enrollment rows. */

    private byte[] crypt(long id, int mode, byte[] nonce, byte[] input) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(ByteBuffer.allocate(8).putLong(id).array());
            return cipher.doFinal(input);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
