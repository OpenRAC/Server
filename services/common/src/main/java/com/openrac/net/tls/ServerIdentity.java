package com.openrac.net.tls;

import com.openrac.identity.ServerKey;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.HexFormat;

/**
 * A service's signing key. Replacing a TLS certificate leaves this identity alone.
 */

public final class ServerIdentity implements ServerKey {
    private static final String ALGORITHM = "Ed25519";

    private final KeyPair keys;

    /**
     * @param keys The service's validated signing pair.
     */

    private ServerIdentity(KeyPair keys) {
        this.keys = keys;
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
            KeyPair pair = KeyPairGenerator.getInstance(ALGORITHM).generateKeyPair();

            writeSecret(secret, pair.getPrivate().getEncoded());
            Files.write(published, pair.getPublic().getEncoded(), StandardOpenOption.CREATE_NEW);

            return new ServerIdentity(pair);
        }

        KeyFactory factory = KeyFactory.getInstance(ALGORITHM);
        PublicKey key = factory.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(published)));
        ServerIdentity identity = new ServerIdentity(new KeyPair(key, factory.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(secret)))));
        Signature verifier = Signature.getInstance(ALGORITHM);

        verifier.initVerify(key);
        verifier.update(key.getEncoded());

        // Publishing the wrong key would invalidate every signature.
        if (!verifier.verify(identity.signChallenge(key.getEncoded()))) throw new IOException("Mismatched signing keys in " + directory);

        return identity;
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
        Signature signer = Signature.getInstance(ALGORITHM);

        signer.initSign(keys.getPrivate());
        signer.update(challenge);

        return signer.sign();
    }

    /**
     * @return The raw Ed25519 public key for player logins and the name directory.
     */

    @Override
    public String publicKey() {
        byte[] encoded = getPublicKey().getEncoded();

        return HexFormat.of().formatHex(encoded, encoded.length - 32, encoded.length);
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
     * @return The public key for the server list.
     */

    public PublicKey getPublicKey() {
        return keys.getPublic();
    }

    /**
     * @return The lower-case SHA-256 fingerprint of the DER SubjectPublicKeyInfo.
     */

    public String getFingerprint() throws GeneralSecurityException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(getPublicKey().getEncoded()));
    }
}
