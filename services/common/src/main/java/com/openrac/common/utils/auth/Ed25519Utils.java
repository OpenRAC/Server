package com.openrac.common.utils.auth;

import com.openrac.common.system.constants.IdentityConstants;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.HexFormat;

/**
 * Ed25519 key pairs of this service: making, reading and signing with them.
 */

public final class Ed25519Utils {
    private static final byte[] probe = new byte[0]; // Any message shows whether a pair matches.

    private Ed25519Utils() {}

    /**
     * @return A new key pair.
     */

    public static KeyPair generate() throws GeneralSecurityException {
        return KeyPairGenerator.getInstance(IdentityConstants.ALGORITHM).generateKeyPair();
    }

    /**
     * Reads a pair from its DER files.
     * @param publicKey The SubjectPublicKeyInfo file.
     * @param privateKey The PKCS#8 file.
     * @return The pair, or null when the two do not belong together.
     */

    public static KeyPair read(Path publicKey, Path privateKey) throws IOException, GeneralSecurityException {
        KeyFactory factory = KeyFactory.getInstance(IdentityConstants.ALGORITHM);
        KeyPair pair = new KeyPair(factory.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(publicKey))),
                factory.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(privateKey))));

        // Publishing the wrong key would invalidate every signature.
        return verify(pair.getPublic(), probe, sign(pair, probe)) ? pair : null;
    }

    /**
     * @param pair The signing pair.
     * @param message The exact bytes to sign.
     * @return The signature.
     */

    public static byte[] sign(KeyPair pair, byte[] message) throws GeneralSecurityException {
        Signature signer = Signature.getInstance(IdentityConstants.ALGORITHM);

        signer.initSign(pair.getPrivate());
        signer.update(message);

        return signer.sign();
    }

    /**
     * @param key The expected signer.
     * @param message The exact bytes signed.
     * @param signature The signature.
     * @return Whether that key signed the message.
     */

    public static boolean verify(PublicKey key, byte[] message, byte[] signature) throws GeneralSecurityException {
        Signature verifier = Signature.getInstance(IdentityConstants.ALGORITHM);

        verifier.initVerify(key);
        verifier.update(message);

        return verifier.verify(signature);
    }

    /**
     * @param key A raw public key in hex, already checked for its length.
     * @return The key.
     */

    public static PublicKey toPublicKey(String key) throws GeneralSecurityException {
        X509EncodedKeySpec spec = new X509EncodedKeySpec(HexFormat.of().parseHex(IdentityConstants.KEY_PREFIX + key));

        return KeyFactory.getInstance(IdentityConstants.ALGORITHM).generatePublic(spec);
    }

    /**
     * @param key A public key.
     * @return Its raw bytes, the end of SubjectPublicKeyInfo, in lower-case hex.
     */

    public static String toHex(PublicKey key) {
        byte[] encoded = key.getEncoded();

        return HexFormat.of().formatHex(encoded, encoded.length - IdentityConstants.KEY_BYTES, encoded.length);
    }
}
