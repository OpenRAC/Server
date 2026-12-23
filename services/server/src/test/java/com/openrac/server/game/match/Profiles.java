package com.openrac.server.game.match;

import com.openrac.SignedResults;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.directory.RecoveryWait;

import java.util.Set;

/**
 * The directory entries of the two players in {@link SignedResults}.
 */

public final class Profiles {
    private Profiles() {}

    /**
     * @param root A player's key.
     * @return The player, or null for anybody else.
     */

    public static Profile find(String root) {
        if (root.equals(SignedResults.FIRST_KEY)) return create(root, 10, "Ratchet");
        if (root.equals(SignedResults.SECOND_KEY)) return create(root, 20, "Clank");

        return null;
    }

    /**
     * @param root The player's key.
     * @param account Its account.
     * @param name Its name.
     * @return An old entry with nothing else in it.
     */

    private static Profile create(String root, long account, String name) {
        return new Profile(root, 1, account, Set.of(), name, "", "", 0, 0, false, RecoveryWait.empty);
    }
}
