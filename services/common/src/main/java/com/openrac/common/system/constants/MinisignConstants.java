package com.openrac.common.system.constants;

/**
 * The parts of minisign's keys and signatures, in bytes.
 */

public final class MinisignConstants {
    public static final int ALGORITHM_BYTES = 2;
    public static final int ID_BYTES = 8;
    public static final int KEY_START = ALGORITHM_BYTES + ID_BYTES;
    public static final int SIGNATURE_BYTES = 64;
    public static final int DIGEST_BITS = 512;
}
