package com.openrac.common.net.tls;

import com.openrac.common.utils.HashUtils;
import com.openrac.common.utils.auth.Ed25519Utils;
import com.openrac.common.utils.auth.ServerKey;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PublicKey;
import java.util.HexFormat;

/**
 * A service's signing key. Replacing a TLS certificate leaves this identity alone.
 */

public final class ServerIdentity implements ServerKey {
    private final KeyPair keys;

    /**
     * @param keys The service's validated signing pair.
     */

    private ServerIdentity(KeyPair keys) {
        this.keys = keys;
    }

    /**
     * @param bytes The challenge or directory record.
     * @return The service's signature in wire format.
     */

    @Override
    public String sign(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(signChallenge(bytes));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /**
     * @return The raw Ed25519 public key for player logins and the name directory.
     */

    @Override
    public String publicKey() {
        return Ed25519Utils.toHex(getPublicKey());
    }

    /**
     * Creates the files together on first start. An incomplete or mismatched identity stops startup.
     * @param directory The service's own data directory.
     * @return The persistent signing identity.
     */

    static ServerIdentity load(Path directory) throws IOException, GeneralSecurityException {
        Path secret = directory.resolve("identity.pk8");
        Path published = directory.resolve("identity.pub");

        // Never rotate a key because one file disappeared.
        if (Files.notExists(secret) && Files.notExists(published)) {
            KeyPair created = Ed25519Utils.generate();

            writeSecret(secret, created.getPrivate().getEncoded());
            Files.write(published, created.getPublic().getEncoded(), StandardOpenOption.CREATE_NEW);

            return new ServerIdentity(created);
        }

        KeyPair pair = Ed25519Utils.read(published, secret);

        // Clients would refuse every signature under the published key.
        if (pair == null) throw new IOException("Mismatched signing keys in " + directory);

        return new ServerIdentity(pair);
    }

    /**
     * Restricts a new key before writing any bytes.
     * @param path The new file.
     * @param bytes The encoded key.
     */

    static void writeSecret(Path path, byte[] bytes) throws IOException {
        // Windows inherits the data directory's ACL.
        if (path.getFileSystem().supportedFileAttributeViews().contains("posix"))
            Files.createFile(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        else Files.createFile(path);

        Files.write(path, bytes, StandardOpenOption.WRITE);
    }

    /**
     * Signs the exact challenge bytes supplied by the login protocol.
     * @param challenge The encoded challenge.
     * @return The Ed25519 signature.
     */

    public byte[] signChallenge(byte[] challenge) throws GeneralSecurityException {
        return Ed25519Utils.sign(keys, challenge);
    }

    /**
     * @return The public key for the server list.
     */

    public PublicKey getPublicKey() {
        return keys.getPublic();
    }

    /**
     * @return The lower-case SHA-256 fingerprint of the DER SubjectPublicKeyInfo.
     */

    public String getFingerprint() {
        return HashUtils.toHex(getPublicKey().getEncoded());
    }
}
