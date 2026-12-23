package com.openrac.server.game.party;

import com.openrac.common.net.packets.out.TimePacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.PartyConstants;

import java.util.List;

/**
 * Adds what the server measured of a party's members to a clock reply, for the scoreboard. It
 * takes no lock: one snapshot of the members keeps the record consistent.
 */

public final class ScorePings {
    /**
     * Appends each member's round trip. The session id names a console even if it has two seats,
     * and 65535 clears an old sample.
     * @param viewer The session requesting the time.
     * @param reply The reply with the two timestamps and the challenge.
     * @param now The server time of the reply in milliseconds.
     */

    public static void append(Session viewer, TimePacket reply, long now) {
        // Older clients echo a fixed length challenge.
        if (!viewer.hasFilters() || !viewer.getClient().hasExtension(CapabilityConstants.EXT_SCORE_PING)) return;

        Party party = viewer.getParty();

        // Lobby players have no shared scoreboard.
        if (party == null) return;

        // One snapshot keeps the record count stable during departures.
        List<Session> members = List.copyOf(party.getMembers());

        // A session changing parties may still reference its former one.
        if (!members.contains(viewer) || members.size() > PartyConstants.MAX_SLOTS || party != viewer.getParty()) return;

        reply.writeUnsignedByte(members.size());

        for (Session member : members) {
            reply.writeInt(member.getId());
            reply.writeShort((short) member.getLatency().getSample(now));
        }
    }
}
