package com.openrac.hub.accounts.identity;

import com.ibm.icu.text.SpoofChecker;

import com.openrac.hub.accounts.AccountController;

import java.util.Locale;
import java.util.Set;

/**
 * The game's printable alphabet, plus UTS 39 and its narrow glyphs.
 */

public final class Names {
    private static final SpoofChecker checker = new SpoofChecker.Builder().build();
    private static final Set<String> reserved = Set.of(skeleton("admin"), skeleton("server"), skeleton("system"), skeleton("OpenRAC"));

    /**
     * @param name A candidate display name.
     * @return Its case-insensitive confusable index.
     */

    public static String skeleton(String name) {
        return checker.getSkeleton(name.toLowerCase(Locale.ROOT).replace('1', 'i').replace('l', 'i').replace('0', 'o'));
    }

    /**
     * @param name A proposed public name.
     * @return Whether it fits and cannot imitate a service.
     */

    public static boolean allowed(String name) {
        String folded = skeleton(name);

        return AccountController.isValidName(name) && !reserved.contains(folded)
                && !folded.startsWith("guest ") && !folded.startsWith("key #") && !folded.startsWith("[server]");
    }

    /**
     * @param name Name from HELLO.
     * @return A guest label outside the claimable namespace.
     */

    public static String guest(String name) {
        // Invalid names cannot enter the game's member lists.
        return "Guest " + (allowed(name) ? name.substring(0, Math.min(10, name.length())) : "Player");
    }
}
