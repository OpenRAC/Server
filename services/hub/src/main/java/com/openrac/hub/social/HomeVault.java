package com.openrac.hub.social;

import com.openrac.common.database.social.HomeDao;
import com.openrac.common.database.social.HomeRow;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.system.constants.SocialConstants;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Seals every social record before it reaches the database, even its routing metadata. Only this
 * hub's identity opens them again. The launcher encrypts its portable lists separately, with a key
 * only the player has.
 */

public final class HomeVault {
    private final HomeDao homes;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    /**
     * Opens the vault.
     * @param homes Where the sealed records are kept.
     * @param identity The hub's stable signing identity.
     */

    public HomeVault(HomeDao homes, ServerKey identity) {
        this.homes = homes;

        // Ed25519 is deterministic, and this message never crosses the wire.
        String secret = identity.sign(SocialConstants.VAULT_DOMAIN.getBytes(StandardCharsets.UTF_8));

        key = new SecretKeySpec(HexFormat.of().parseHex(PlayerKeys.hash(secret)), "AES");
    }

    /**
     * Opens every stored record.
     * @return Each slot's contents.
     */

    public Map<String, String> load() {
        Map<String, String> records = new HashMap<>();

        for (HomeRow row : homes.findAll()) records.put(row.slot(), open(row.slot(), row.sealed()));

        return records;
    }

    /**
     * Seals and stores records that belong together.
     * @param records Each slot's new contents.
     */

    public void save(Map<String, String> records) {
        homes.saveAll(records.entrySet().stream().map(entry -> new HomeRow(entry.getKey(), seal(entry.getKey(), entry.getValue()))).toList());
    }

    /**
     * @param slot The record's slot, which the seal is bound to.
     * @param text Its contents.
     * @return The nonce in hex, then the ciphertext in Base64.
     */

    private String seal(String slot, String text) {
        byte[] nonce = new byte[SocialConstants.VAULT_NONCE_BYTES];

        random.nextBytes(nonce);

        return HexFormat.of().formatHex(nonce) + Base64.getEncoder().encodeToString(crypt(Cipher.ENCRYPT_MODE, slot, nonce, text.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * @param slot The slot the record was read from.
     * @param sealed The record as stored.
     * @return Its contents.
     */

    private String open(String slot, String sealed) {
        int digits = SocialConstants.VAULT_NONCE_BYTES * 2;
        byte[] nonce = HexFormat.of().parseHex(sealed, 0, digits);

        return new String(crypt(Cipher.DECRYPT_MODE, slot, nonce, Base64.getDecoder().decode(sealed.substring(digits))), StandardCharsets.UTF_8);
    }

    /**
     * @param mode Whether to encrypt or decrypt.
     * @param slot The slot, authenticated with the contents.
     * @param nonce The record's nonce.
     * @param data The input.
     * @return The output.
     */

    private byte[] crypt(int mode, String slot, byte[] nonce, byte[] data) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");

            cipher.init(mode, key, new GCMParameterSpec(SocialConstants.VAULT_TAG_BITS, nonce));
            cipher.updateAAD(slot.getBytes(StandardCharsets.UTF_8));

            return cipher.doFinal(data);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Home storage key or record changed.", exception);
        }
    }
}
