package com.openrac.hub.social;

import com.openrac.hub.social.model.InvitationKind;

/**
 * What ties one player's home to another player. Each end holds its own part, so every method
 * changes only the home it is given.
 */

final class HomeLinks {

    /** Holds static helpers only. */

    private HomeLinks() {}

    /**
     * Forgets everything between a player and another, except a block.
     * @param home The player's home.
     * @param root The other identity.
     */

    static void removeAll(HomeState home, String root) {
        home.getInbox().removeAll(root);
        home.getInvited().remove(root);
        removeFriend(home, root);
    }

    /**
     * Forgets a friendship, its requests and its vote. A stranger's clan invitation stays.
     * @param home The player's home.
     * @param root The other identity.
     */

    static void removeFriend(HomeState home, String root) {
        home.getInbox().remove(InvitationKind.FRIEND, root);
        home.getInbox().remove(InvitationKind.GAME, root);
        home.getOutgoing().remove(root);
        home.getApprovals().remove(root);
        home.getFriends().remove(root);
        home.getCarried().remove(root);
        home.getRecovery().removeTrustee(root, home.getRevision() + 1);
    }

    /**
     * @param home A player's home.
     * @param root Another identity.
     * @return Whether anything there refers to it.
     */

    static boolean isLinked(HomeState home, String root) {
        return home.getFriends().containsKey(root) || home.getBlocks().contains(root) || home.getInvited().containsKey(root)
                || home.getOutgoing().containsKey(root) || home.getInbox().isFrom(root);
    }
}
