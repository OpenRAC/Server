package com.openrac.common.utils.auth;

import io.netty.channel.Channel;

import com.openrac.common.net.tls.ServerTls;
import com.openrac.common.system.constants.IdentityConstants;

import java.io.IOException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;

/**
 * The key each service signs with. TLS can install its identity directly, and standalone deployments
 * may supply the same JDK key pair as two DER files. No second identity is generated here.
 */

public final class ServerKeys {
    private static ServerKey key; // Guarded by the class. Null until one is installed or read.

    private ServerKeys() {}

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
        // Most installations use each listener's own persistent key.
        if (key == null && !IdentityConstants.IDENTITY_KEY.isEmpty()) key = load(IdentityConstants.IDENTITY_KEY);

        return key;
    }

    /**
     * @param file The private key's path. The public key is beside it, under the same name and .pub.
     * @return The identity.
     */

    private static ServerKey load(String file) {
        try {
            KeyPair pair = Ed25519Utils.read(Path.of(file + ".pub"), Path.of(file));

            // A mismatched pair would produce unverifiable log entries.
            if (pair == null) throw new IllegalStateException("Mismatched identity keys.");

            return new ServerKey.Jdk(pair);
        } catch (IOException | GeneralSecurityException exception) {
            throw new IllegalStateException("Cannot read the server identity.", exception);
        }
    }
}
