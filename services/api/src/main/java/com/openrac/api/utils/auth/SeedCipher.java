package com.openrac.api.utils.auth;

import com.openrac.api.system.constants.AuthConstants;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Encrypts authenticator seeds with a key only this service can derive, so a copy of the database
 * cannot produce codes.
 */

public final class SeedCipher {
    private static final String KEY_DOMAIN = "openrac-totp-storage-v1"; // Keeps the key apart from every other use of the identity.
    private static final String ALGORITHM = "AES";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    private final SecretKeySpec key;

    /**
     * @param identity The API's own signing key.
     */

    public SeedCipher(ServerKey identity) {
        String signature = identity.sign(KEY_DOMAIN.getBytes(StandardCharsets.UTF_8));
        key = new SecretKeySpec(HexFormat.of().parseHex(PlayerKeys.hash(signature)), ALGORITHM);
    }

    /**
     * @param account The operator the seed belongs to.
     * @param seed Its authenticator seed.
     * @return The encrypted seed, as text.
     */

    public String seal(long account, byte[] seed) {
        byte[] nonce = Secrets.createBytes(AuthConstants.SEAL_NONCE_BYTES);
        byte[] encrypted = apply(account, Cipher.ENCRYPT_MODE, nonce, seed);
        return Base64.getEncoder().encodeToString(ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array());
    }

    /**
     * @param account The operator the seed belongs to.
     * @param sealed An encrypted seed.
     * @return The seed.
     */

    public byte[] open(long account, String sealed) {
        ByteBuffer bytes = ByteBuffer.wrap(Base64.getDecoder().decode(sealed));
        byte[] nonce = new byte[AuthConstants.SEAL_NONCE_BYTES];
        bytes.get(nonce);
        byte[] encrypted = new byte[bytes.remaining()];
        bytes.get(encrypted);
        return apply(account, Cipher.DECRYPT_MODE, nonce, encrypted);
    }

    /**
     * Binds the text to its account, so two operators' rows cannot be swapped.
     * @param account The operator.
     * @param mode Whether to encrypt or decrypt.
     * @param nonce A number never used before with this key.
     * @param input What to encrypt or decrypt.
     * @return The other form.
     */

    private byte[] apply(long account, int mode, byte[] nonce, byte[] input) {
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(mode, key, new GCMParameterSpec(AuthConstants.SEAL_TAG_BITS, nonce));
            cipher.updateAAD(ByteBuffer.allocate(Long.BYTES).putLong(account).array());
            return cipher.doFinal(input);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
