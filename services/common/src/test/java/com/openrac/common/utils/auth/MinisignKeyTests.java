package com.openrac.common.utils.auth;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/**
 * Checks a real list of the mod index, and what happens when anything of it is changed.
 */

@DisplayName("Minisign Key Tests")
class MinisignKeyTests {
    private static final String KEY = "RWTRyNhYd3ZmVD6D7bpwgx0gkbVzLreP78vnKxtLVJzQfzhag3JbX1Zc";

    /**
     * @param name A file of the mod index.
     * @return Its bytes.
     */

    private static byte[] read(String name) throws IOException {
        try (InputStream stream = MinisignKeyTests.class.getResourceAsStream("/minisign/" + name)) {
            return stream.readAllBytes();
        }
    }

    @Test
    @DisplayName("A signed file is accepted and gives its trusted comment")
    void testSigned() throws IOException, GeneralSecurityException {
        String comment = MinisignKey.read(KEY).verify(read("maps.json"), read("maps.json.minisig"));

        Assertions.assertTrue(comment.startsWith("OpenRAC map index, serial "), comment);
    }

    @Test
    @DisplayName("A changed file, comment or key is refused")
    void testChanged() throws IOException, GeneralSecurityException {
        byte[] file = read("maps.json");
        byte[] signature = read("maps.json.minisig");
        String text = new String(signature, StandardCharsets.UTF_8);
        MinisignKey key = MinisignKey.read(KEY);

        file[file.length / 2] ^= 1;
        refuse(key, file, signature);
        file[file.length / 2] ^= 1;
        refuse(key, file, text.replace("serial ", "serial 9").getBytes(StandardCharsets.UTF_8));
        refuse(key, file, text.replaceFirst("\nR", "\nS").getBytes(StandardCharsets.UTF_8));
        refuse(key, file, text.replace("trusted comment: OpenRAC", "x").getBytes(StandardCharsets.UTF_8));
        refuse(key, file, new byte[0]);
        refuse(new MinisignKey(key.id(), Ed25519Utils.generate().getPublic()), file, signature);
    }

    /**
     * @param key The key to check with.
     * @param file The file.
     * @param signature Its .minisig file.
     */

    private static void refuse(MinisignKey key, byte[] file, byte[] signature) {
        Assertions.assertThrows(GeneralSecurityException.class, () -> key.verify(file, signature));
    }
}
