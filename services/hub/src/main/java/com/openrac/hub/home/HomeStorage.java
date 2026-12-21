package com.openrac.hub.home;

import com.openrac.hub.database.Sql;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * A hub has one Directory writer. A friendship, its two inbox changes and
 * replication work commit together. Even routing metadata is sealed on disk.
 * The launcher separately encrypts the portable lists with a player-only key.
 */
public final class HomeStorage {
    private final Sql sql;
    private final Map<String, String> memory = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private SecretKeySpec key;

    /**
     * Opens the social store.
     * @param sql Hub database, or null for volatile storage.
     */

    public HomeStorage(Sql sql) {
        this.sql = sql;
    }

    /**
     * Loads the sealed rows under the hub identity.
     * @param identity Stable signing identity.
     * @param accept Consumer of each slot and its decrypted contents.
     */

    public void load(ServerKey identity, BiConsumer<String, String> accept) {
        // Deterministic Ed25519, in a private domain never signed on the wire.
        String secret = identity.sign("openrac-private-home-store-v1".getBytes(StandardCharsets.UTF_8));
        key = new SecretKeySpec(HexFormat.of().parseHex(PlayerKeys.hash(secret)), "AES");
        if (sql == null) memory.forEach((id, value) -> accept.accept(id, open(id, value)));
        else sql.queryAll("SELECT slot, sealed FROM social_home", row -> {
            String id = row.getString(1);
            accept.accept(id, open(id, row.getString(2)));
            return true;
        });
    }

    void save(Map<String, String> changes) {
        Map<String, String> sealed = new HashMap<>();
        changes.forEach((id, value) -> sealed.put(id, seal(id, value)));
        if (sql == null) memory.putAll(sealed);
        else sql.transaction(tx -> sealed.forEach((id, value) -> tx.update("""
                INSERT INTO social_home (slot, sealed) VALUES (?, ?)
                ON CONFLICT (slot) DO UPDATE SET sealed = EXCLUDED.sealed
                """, id, value)));
    }

    private byte[] crypt(int mode, String id, byte[] nonce, byte[] data) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Home storage key or record changed.", e);
        }
    }

    private String seal(String id, String text) {
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        return HexFormat.of().formatHex(nonce) + Base64.getEncoder().encodeToString(
                crypt(Cipher.ENCRYPT_MODE, id, nonce, text.getBytes(StandardCharsets.UTF_8)));
    }

    private String open(String id, String text) {
        byte[] nonce = HexFormat.of().parseHex(text, 0, 24);
        return new String(crypt(Cipher.DECRYPT_MODE, id, nonce, Base64.getDecoder().decode(text.substring(24))), StandardCharsets.UTF_8);
    }
}
