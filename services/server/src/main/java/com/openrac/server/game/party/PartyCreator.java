package com.openrac.server.game.party;

import com.openrac.common.utils.Utils;
import com.openrac.server.game.session.Session;

/**
 * Who opened a party, which stays the same when the host changes. Its powers go by the session's
 * id, and its limit of one open party by its identity. Only touched under the membership lock,
 * apart from the id and the address, which never change.
 */

public final class PartyCreator {
    private final int id;
    private final String address;
    private String subject; // Empty once the creator has left.

    /**
     * @param host The session that opened the party.
     */

    PartyCreator(Session host) {
        this.id = host.getId();
        this.address = Utils.getAddress(host.getChannel().remoteAddress());
        this.subject = host.getSubject();
    }

    /**
     * Forgets the creator once it has left, so that it can open another party while this one goes on.
     * @param session The member who left.
     */

    public void forget(Session session) {
        // Anybody else leaving changes nothing here.
        if (is(session)) subject = "";
    }

    /**
     * @param session A session.
     * @return Whether it opened this party.
     */

    public boolean is(Session session) {
        return session.getId() == id;
    }

    /**
     * @param subject A player's subject, as {@link Session#getSubject} names it.
     * @return Whether that player opened this party and is still in it.
     */

    public boolean isPresent(String subject) {
        return this.subject.equals(subject);
    }

    /**
     * @return The address the party was opened from, empty when it has none.
     */

    public String getAddress() {
        return address;
    }
}
