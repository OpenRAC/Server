package com.openrac.hub.utils;

import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * Random values that are used once.
 */

public final class Nonces {
    private static final SecureRandom random = new SecureRandom();

    /**
     * @return 32 random bytes in hex.
     */

    public static String create() {
        return HexFormat.of().formatHex(createBytes(32));
    }

    /**
     * @param length How many bytes.
     * @return Random bytes.
     */

    public static byte[] createBytes(int length) {
        byte[] bytes = new byte[length];

        random.nextBytes(bytes);

        return bytes;
    }
}
