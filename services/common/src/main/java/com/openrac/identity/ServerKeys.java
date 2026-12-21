package com.openrac.identity;

import io.netty.channel.Channel;

import com.openrac.net.tls.ServerTls;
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
     * The hub and game share a JVM in all mode. Each signs with its own listener's identity.
     * @param channel The connection that received HELLO or BEGIN.
     * @return The identity for this service, or null on an unconfigured legacy pipeline.
     */

    public static ServerKey forChannel(Channel channel) {
        return resolve(ServerTls.getIdentity(channel));
    }

    /**
     * @param service The signing identity loaded alongside this service's certificate.
     * @return An operator override if supplied, otherwise the service identity.
     */

    public static ServerKey resolve(ServerKey service) {
        ServerKey override = current();

        // An operator key outranks the listener's own identity.
        return override == null ? service : override;
    }

    /**
     * @return An explicitly installed or provisioned identity, or null by default.
     */

    public static synchronized ServerKey current() {
        // An injected key always takes precedence over files.
        if (key != null) return key;

        String file = Environment.getString("IDENTITY_KEY", "");

        // Most installations use each listener's own persistent key.
        if (file.isEmpty()) return null;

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
