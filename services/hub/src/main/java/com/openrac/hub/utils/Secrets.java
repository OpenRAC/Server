package com.openrac.hub.utils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Compares credentials without telling how much of a guess was right.
 */

public final class Secrets {
    /**
     * @param expected The operator's setting or a digest the hub made.
     * @param supplied What the peer sent.
     * @return Whether they match. A blank setting matches nothing.
     */

    public static boolean matches(String expected, String supplied) {
        return !expected.isBlank() && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8));
    }
}
