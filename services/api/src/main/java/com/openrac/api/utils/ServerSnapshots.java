package com.openrac.api.utils;

import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerRoom;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads what the hub says about a server, including one that has not reported yet.
 */

public final class ServerSnapshots {
    private static final String GUEST_PREFIX = "guest-";

    private ServerSnapshots() {}

    /**
     * @param server A registered server.
     * @return Its players, none before its first report.
     */

    public static List<ServerMember> getMembers(ServerSnapshot server) {
        return server.report() == null ? List.of() : server.report().sessions();
    }

    /**
     * @param server A registered server.
     * @return Its rooms, none before its first report.
     */

    public static List<ServerRoom> getRooms(ServerSnapshot server) {
        return server.report() == null ? List.of() : server.report().rooms();
    }

    /**
     * @param server A registered server.
     * @return The game played in each room, by the room's code.
     */

    public static Map<String, String> getRoomGames(ServerSnapshot server) {
        Map<String, String> games = new HashMap<>();
        for (ServerRoom room : getRooms(server)) games.put(room.code(), room.game());

        return games;
    }

    /**
     * @param server A registered server.
     * @return Its name, or its region and number when it left the name empty.
     */

    public static String getLabel(ServerSnapshot server) {
        return server.name().isBlank() ? server.region() + " " + server.id() : server.name().strip();
    }

    /**
     * @param server A registered server.
     * @param capability One of the bits in AdminConstants.
     * @return Whether it said it can do that.
     */

    public static boolean hasCapability(ServerSnapshot server, int capability) {
        return (server.capabilities() & capability) != 0;
    }

    /**
     * @param member A player on a server.
     * @return What a kick names, since every guest has the same account.
     */

    public static String getHandle(ServerMember member) {
        return member.account() == 0 ? getGuestHandle(member.session()) : Long.toString(member.account());
    }

    /**
     * @param session A guest's session.
     * @return What stands for the guest where an account would.
     */

    public static String getGuestHandle(int session) {
        return GUEST_PREFIX + session;
    }

    /**
     * @param server A server's registration.
     * @param code A room's code there.
     * @return What names the room across the network.
     */

    public static String getRoomId(int server, String code) {
        return server + "-" + code;
    }
}
