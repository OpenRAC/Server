package com.openrac.server.game.party;

import com.openrac.server.game.chat.Social;
import com.openrac.server.game.session.Session;

/**
 * One unanswered invitation, tied to both players and to the party as it was when it was sent.
 * @param sender The session that invited.
 * @param recipient The player it invited.
 * @param party The party it leads to.
 * @param revision The party's revision when it was sent.
 * @param until When it is withdrawn, as Clock.now().
 */

public record GameInvite(Session sender, Session recipient, Party party, int revision, long until) {
    /**
     * @param now The time, as Clock.now().
     * @return Whether it still leads to the same game, through a player neither side has blocked.
     */

    public boolean isValid(long now) {
        return now < until && sender.getParty() == party && revision == party.getSettings().getRevision() && !Social.isBlocked(sender, recipient);
    }
}
