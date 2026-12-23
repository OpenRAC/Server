package com.openrac.server.party;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.out.TimePacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;

import java.util.List;

/** Adds recent server measurements for the requesting player's party to a clock reply. */
public final class ScorePings {
    private ScorePings() {}

    /**
     * The session id identifies a console even if it has two seats. A value of 65535 clears an old sample.
     * @param viewer The session requesting the time.
     * @param reply The reply with the two timestamps and the challenge.
     * @param now The server time of the reply in milliseconds.
     */
    public static void append(Session viewer, TimePacket reply, long now) {
        // Older clients echo a fixed length challenge.
        if (!viewer.filters() || (viewer.extensions() & NetworkConstants.EXT_SCORE_PING) == 0) return;
        Party party = viewer.getParty();
        // Lobby players have no shared scoreboard.
        if (party == null) return;

        // One snapshot keeps the record count stable during departures.
        List<Session> members = List.copyOf(party.getMembers());
        // A session changing parties may still reference its former one.
        if (!members.contains(viewer) || members.size() > Constants.MAX_SLOTS || party != viewer.getParty()) return;
        reply.writeUnsignedByte(members.size());
        for (Session member : members) {
            reply.writeInt(member.getId());
            reply.writeShort((short) member.latency.sample(now));
        }
    }
}
