package com.openrac.identity;

import com.openrac.system.Environment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

/**
 * TLS can install its identity directly. Standalone deployments may supply the
 * same JDK key pair as two DER files. No second identity is generated here.
 */

public final class ServerKeys {
    private static volatile ServerKey key;

    /**
     * @param identity The server key used by the TLS service.
     */

    public static synchronized void install(ServerKey identity) {
        key = identity;
    }

    /**
     * @return The configured identity, or null during the legacy rollout.
     */

    public static synchronized ServerKey current() {
        String file = Environment.getString("IDENTITY_KEY", "");

        // An injected key always takes precedence over files.
        if (key != null || file.isEmpty()) return key;

        try {
            KeyFactory factory = KeyFactory.getInstance("Ed25519");
            KeyPair pair = new KeyPair(factory.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(Path.of(file + ".pub")))),
                    factory.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(Path.of(file)))));
            ServerKey loaded = new ServerKey.Jdk(pair);

            // A mismatched pair would produce unverifiable log entries.
            if (!PlayerKeys.verify(loaded.publicKey(), "", loaded.sign(new byte[0]))) throw new IllegalStateException("Mismatched identity keys.");

            key = loaded;
            return key;
        } catch (IOException | GeneralSecurityException exception) {
            throw new IllegalStateException("Cannot read the server identity.", exception);
        }
    }
}
