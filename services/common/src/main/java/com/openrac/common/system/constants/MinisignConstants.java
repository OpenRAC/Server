package com.openrac.common.system.constants;

/**
 * The parts of minisign's keys and signatures: sizes in bytes and the lines of a signature file.
 */

public final class MinisignConstants {
    public static final int ALGORITHM_BYTES = 2;
    public static final int ID_BYTES = 8;
    public static final int KEY_START = ALGORITHM_BYTES + ID_BYTES;
    public static final int SIGNATURE_BYTES = 64;
    public static final int DIGEST_BITS = 512;

    // Lines of a .minisig file, after its untrusted comment.
    public static final int SIGNATURE_LINES = 4;
    public static final int SIGNATURE_LINE = 1;
    public static final int COMMENT_LINE = 2;
    public static final int SEAL_LINE = 3;
}
