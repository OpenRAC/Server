package com.openrac.common.utils.auth;

import com.openrac.common.system.constants.MinisignConstants;

import org.bouncycastle.crypto.digests.Blake2bDigest;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.SignatureException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

/**
 * A minisign public key, as OpenRAC signs its mod index with.
 * @param id The key's number, which a signature names.
 * @param key The Ed25519 key.
 */

public record MinisignKey(byte[] id, PublicKey key) {
    private static final String HASHED = "ED"; // The file's BLAKE2b digest is signed, not the file.
    private static final String COMMENT = "trusted comment: ";

    /**
     * @param text The key line of a .pub file.
     * @return The key.
     */

    public static MinisignKey read(String text) throws GeneralSecurityException {
        byte[] raw = Base64.getDecoder().decode(text);

        return new MinisignKey(Arrays.copyOfRange(raw, MinisignConstants.ALGORITHM_BYTES, MinisignConstants.KEY_START),
                Ed25519Utils.toPublicKey(HexFormat.of().formatHex(raw, MinisignConstants.KEY_START, raw.length)));
    }

    /**
     * Checks a file against its .minisig file.
     * @param file The file.
     * @param signature The whole .minisig file.
     * @return The trusted comment, which the signature covers too.
     * @throws GeneralSecurityException If this key did not sign the file.
     */

    public String verify(byte[] file, byte[] signature) throws GeneralSecurityException {
        String[] lines = new String(signature, StandardCharsets.UTF_8).split("\r?\n");

        // A comment, the signature, the trusted comment, and the signature of both.
        if (lines.length != MinisignConstants.SIGNATURE_LINES || !lines[MinisignConstants.COMMENT_LINE].startsWith(COMMENT))
            throw new SignatureException("not a minisign signature");

        byte[] signed;
        byte[] sealed;

        try {
            signed = Base64.getDecoder().decode(lines[MinisignConstants.SIGNATURE_LINE]);
            sealed = Base64.getDecoder().decode(lines[MinisignConstants.SEAL_LINE]);
        } catch (IllegalArgumentException invalid) {
            throw new SignatureException("not a minisign signature", invalid);
        }

        // Old signatures of the bare file are not made any more.
        if (signed.length != MinisignConstants.KEY_START + MinisignConstants.SIGNATURE_BYTES || sealed.length != MinisignConstants.SIGNATURE_BYTES
                || !HASHED.equals(new String(signed, 0, MinisignConstants.ALGORITHM_BYTES, StandardCharsets.US_ASCII)))
            throw new SignatureException("not a minisign signature");

        byte[] proof = Arrays.copyOfRange(signed, MinisignConstants.KEY_START, signed.length);
        byte[] comment = lines[MinisignConstants.COMMENT_LINE].substring(COMMENT.length()).getBytes(StandardCharsets.UTF_8);
        byte[] covered = Arrays.copyOf(proof, proof.length + comment.length);

        System.arraycopy(comment, 0, covered, proof.length, comment.length);

        // The number only says which key to try. The signatures decide.
        if (!Arrays.equals(signed, MinisignConstants.ALGORITHM_BYTES, MinisignConstants.KEY_START, id, 0, MinisignConstants.ID_BYTES) || !Ed25519Utils.verify(key, digest(file), proof)
                || !Ed25519Utils.verify(key, covered, sealed))
            throw new SignatureException("signed by another key, or changed");

        return new String(comment, StandardCharsets.UTF_8);
    }

    /**
     * @param file A file.
     * @return Its BLAKE2b-512 digest, which is what gets signed.
     */

    public static byte[] digest(byte[] file) {
        Blake2bDigest digest = new Blake2bDigest(MinisignConstants.DIGEST_BITS);
        byte[] result = new byte[digest.getDigestSize()];

        digest.update(file, 0, file.length);
        digest.doFinal(result, 0);

        return result;
    }
}
