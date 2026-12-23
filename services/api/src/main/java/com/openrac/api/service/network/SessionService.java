package com.openrac.api.service.network;

import com.openrac.api.model.LiveFeed;
import com.openrac.api.model.message.network.SessionResponse;
import com.openrac.api.model.message.network.SessionServerResponse;
import com.openrac.api.utils.GameNames;
import com.openrac.api.utils.ServerSnapshots;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.system.constants.AdminConstants;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Shows who is playing right now, and how well their connection holds.
 */

public final class SessionService {
    private final NetworkService network;
    private final TrafficService traffic;

    /**
     * @param network What the hub last said.
     * @param traffic Knows what players share about their machines.
     */

    public SessionService(NetworkService network, TrafficService traffic) {
        this.network = network;
        this.traffic = traffic;
    }

    /**
     * @return Everyone online.
     */

    public List<SessionResponse> getSessions() {
        network.requireOnline();
        return getSessions(0);
    }

    /**
     * @param account An account, zero for everyone.
     * @return Where it plays.
     */

    public List<SessionResponse> getSessions(long account) {
        NetworkSnapshot snapshot = network.getSnapshot();
        List<SessionResponse> sessions = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (ServerSnapshot server : snapshot.servers()) {
            for (ServerMember member : ServerSnapshots.getMembers(server)) {
                // A lost connection only holds its seat.
                if (member.away() || account != 0 && member.account() != account) continue;

                sessions.add(describe(server, member));
                seen.add(member.account());
            }
        }
        // Joining a server keeps the hub login, so skip those.
        for (ServerMember login : snapshot.logins())
            if (seen.add(login.account()) && (account == 0 || account == login.account())) sessions.add(describe(null, login));

        return sessions;
    }

    /**
     * @param server The server it plays on, or null while it is only at the hub.
     * @param member The session as the server reports it.
     * @return The session as staff see it.
     */

    SessionResponse describe(ServerSnapshot server, ServerMember member) {
        // Zero stands for the hub itself.
        int registration = server == null ? 0 : server.id();
        boolean inRoom = !member.room().isEmpty();
        return new SessionResponse(registration, member.session(), member.account(), ServerSnapshots.getHandle(member), member.name(), member.ip(),
                member.playerKey(), member.disc(), GameNames.getDiscName(member.disc().name()), member.version(), member.build(), member.modSet(),
                GameNames.getModSetName(member.modSet()), server == null ? null : describeServer(server, member), TimeUtils.toIso(member.since()),
                inRoom ? ServerSnapshots.getRoomId(registration, member.room()) : null, inRoom ? TimeUtils.toIso(member.roomSince()) : null,
                member.rtt(), member.jitter(), member.udp(), member.udpSends(), member.tcpFallback(), member.sends(), member.received(),
                member.drops(), member.integrity(), member.voice(), member.chat(), member.pings(), member.away());
    }

    /**
     * @param server The server it plays on.
     * @param member The session as the server reports it.
     * @return The server, and what the player shares there.
     */

    private SessionServerResponse describeServer(ServerSnapshot server, ServerMember member) {
        LiveFeed.Card card = traffic.getCard(member, server);
        return new SessionServerResponse(ServerSnapshots.getLabel(server), card == null ? null : card.platform(), card == null ? null : card.input(),
                server.getScope(), ServerSnapshots.hasCapability(server, AdminConstants.ACTIONS));
    }
}
