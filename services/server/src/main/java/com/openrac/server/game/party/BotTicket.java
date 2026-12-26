package com.openrac.server.game.party;

import com.openrac.server.game.session.Session;

/**
 * One bot a host may bring into its game.
 * @param owner The host that asked, whose console runs the bot.
 * @param party The party it is for.
 * @param until When it runs out, as Clock.now().
 */

public record BotTicket(Session owner, Party party, long until) {
    /**
     * @param now The time, as Clock.now().
     * @return Whether its owner still plays in the same party.
     */

    public boolean isValid(long now) {
        return now < until && owner.getParty() == party;
    }
}
