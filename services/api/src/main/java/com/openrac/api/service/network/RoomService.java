package com.openrac.api.service.network;

import com.openrac.api.model.message.history.EventResponse;
import com.openrac.api.model.message.network.RoomResponse;
import com.openrac.api.model.message.network.SessionResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.utils.GameNames;
import com.openrac.api.utils.ServerSnapshots;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerRoom;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.system.constants.AdminConstants;

import java.util.ArrayList;
import java.util.List;

/**
 * Shows the open rooms on every server.
 */

public final class RoomService {
    private final NetworkService network;
    private final SessionService sessions;
    private final EventService events;

    /**
     * @param network What the hub last said.
     * @param sessions Describes who is in a room.
     * @param events Knows what happened in a room.
     */

    public RoomService(NetworkService network, SessionService sessions, EventService events) {
        this.network = network;
        this.sessions = sessions;
        this.events = events;
    }

    /**
     * @param server A server's registration, zero for every server.
     * @param state STAGING or STARTED, empty for both.
     * @return The rooms that match, without their history.
     */

    public List<RoomResponse> getRooms(long server, String state) {
        network.requireOnline();
        List<RoomResponse> rooms = new ArrayList<>();
        for (ServerSnapshot region : network.getServers()) {
            if (server != 0 && server != region.id()) continue;

            for (ServerRoom room : ServerSnapshots.getRooms(region))
                if (state.isEmpty() || state.equals(room.state().name())) rooms.add(describe(region, room, null));
        }
        return rooms;
    }

    /**
     * @param sql The request's transaction.
     * @param id A server's registration and a room's code.
     * @return The room, with what happened in it.
     */

    public RoomResponse getRoom(Sql sql, String id) {
        network.requireOnline();
        for (ServerSnapshot region : network.getServers()) {
            for (ServerRoom room : ServerSnapshots.getRooms(region)) {
                if (!id.equals(ServerSnapshots.getRoomId(region.id(), room.code()))) continue;

                return describe(region, room, events.getRoomEvents(sql, region.id(), room.code(), room.since(), Long.MAX_VALUE));
            }
        }
        throw ApiException.missing();
    }

    /**
     * @param server The room's server.
     * @param room The room.
     * @param timeline What happened in it, or null to leave that out.
     * @return It as staff see it.
     */

    private RoomResponse describe(ServerSnapshot server, ServerRoom room, List<EventResponse> timeline) {
        List<ServerMember> occupants = ServerSnapshots.getMembers(server).stream().filter(member -> member.room().equals(room.code())).toList();
        List<SessionResponse> members = occupants.stream().map(member -> sessions.describe(server, member)).toList();
        String hostName = occupants.stream().filter(member -> member.session() == room.host()).map(ServerMember::name).findFirst().orElse(null);
        // An unnamed room is known by its code.
        String name = room.description().isBlank() ? "Room " + room.code() : room.description().strip();

        return new RoomResponse(ServerSnapshots.getRoomId(server.id(), room.code()), ServerSnapshots.hasCapability(server, AdminConstants.ACTIONS),
                server.id(), room.code(), room.state(), name, ServerSnapshots.getLabel(server), room.game(), room.map(), room.mode(),
                GameNames.describe(room.game(), room.map(), room.mode()), room.host(), hostName, room.generation(), TimeUtils.toIso(room.since()),
                new RoomResponse.Settings(room.capacity(), room.description(), room.advert()), members, timeline);
    }
}
