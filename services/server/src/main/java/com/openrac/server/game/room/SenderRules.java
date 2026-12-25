package com.openrac.server.game.room;

import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.datagrams.SecureLink;

/**
 * Whom a room packet may name and reach, for the rules of each game's channels.
 * @param party The party the packets are relayed in.
 * @param seats Who holds each slot.
 */

public record SenderRules(Party party, SeatTable seats) {

    /**
     * @param send The send.
     * @param slot The slot it names.
     * @return Whether its sender holds that slot.
     */

    public boolean isHolder(RelaySend send, int slot) {
        return seats.getHolder(slot) == send.sender();
    }

    /**
     * @param send The send.
     * @param slot The slot it names.
     * @return Whether it goes to the holder of that slot alone, whose game repeats movement and so
     * knows claims.
     */

    public boolean isForHolder(RelaySend send, int slot) {
        Session holder = seats.getHolder(slot);
        SecureLink link = holder == null ? null : holder.getDatagrams().getSecure();

        return holder != null && send.target() == holder.getId() && link != null && link.hasRepeats();
    }

    /**
     * @param send The send.
     * @return Whether it goes to the party's host alone.
     */

    public boolean isToHost(RelaySend send) {
        return send.target() == party.getHost().getId();
    }
}
