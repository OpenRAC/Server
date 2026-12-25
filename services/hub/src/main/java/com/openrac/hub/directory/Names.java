package com.openrac.hub.directory;

import com.ibm.icu.text.SpoofChecker;

import com.openrac.common.system.constants.AccountConstants;
import com.openrac.common.utils.AccountUtils;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.util.Locale;
import java.util.Set;

/**
 * The game's printable alphabet, plus UTS 39 and its narrow glyphs.
 */

public final class Names {
    private static final SpoofChecker checker = new SpoofChecker.Builder().build();
    private static final Set<String> reserved = Set.of(getSkeleton("admin"), getSkeleton("server"), getSkeleton("system"), getSkeleton("OpenRAC"));

    /** Holds static checks only. */

    private Names() {}

    /**
     * @param name Name from HELLO.
     * @return A guest label outside the claimable namespace.
     */

    public static String createGuestName(String name) {
        // Invalid names cannot enter the game's member lists.
        return "Guest " + (isAllowed(name) ? name.substring(0, Math.min(DirectoryConstants.GUEST_NAME_LENGTH, name.length())) : "Player");
    }

    /**
     * @param name A candidate display name.
     * @return Its case-insensitive confusable index.
     */

    static String getSkeleton(String name) {
        return checker.getSkeleton(name.toLowerCase(Locale.ROOT).replace('1', 'i').replace('l', 'i').replace('0', 'o'));
    }

    /**
     * New claims alone check this, so a name taken earlier still loads.
     * @param name A proposed public name.
     * @return Whether it reads like the label of an account without a name.
     */

    static boolean isUnnamedLabel(String name) {
        return getSkeleton(name).startsWith(getSkeleton(AccountConstants.UNNAMED_PREFIX));
    }

    /**
     * @param name A proposed public name.
     * @return Whether it fits and cannot imitate a service.
     */

    static boolean isAllowed(String name) {
        String folded = getSkeleton(name);

        return AccountUtils.isValidName(name) && !reserved.contains(folded)
                && !folded.startsWith("guest ") && !folded.startsWith("key #") && !folded.startsWith("[server]");
    }
}
