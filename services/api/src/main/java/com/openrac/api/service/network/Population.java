package com.openrac.api.service.network;

import com.openrac.api.system.constants.LiveConstants;
import com.openrac.api.utils.ServerSnapshots;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerRoom;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Counts one snapshot's players by game and disc, and its rooms by state.
 */

final class Population {
    private final Map<String, Integer> games = new HashMap<>();
    private final Map<String, Integer> discs = new HashMap<>();
    private final Map<String, Integer> roomStates = new HashMap<>();

    /**
     * @param snapshot What the hub said.
     */

    Population(NetworkSnapshot snapshot) {
        Set<Long> seen = new HashSet<>();
        for (ServerSnapshot server : snapshot.servers()) count(server, seen);

        // Joining a server keeps the hub login, so skip those.
        for (ServerMember login : snapshot.logins()) if (seen.add(login.account())) count(login, LiveConstants.LOBBY);
    }

    /**
     * @param server A registered server.
     * @param seen Every account counted so far.
     */

    private void count(ServerSnapshot server, Set<Long> seen) {
        for (ServerRoom room : ServerSnapshots.getRooms(server)) roomStates.merge(room.state().name(), 1, Integer::sum);

        Map<String, String> roomGames = ServerSnapshots.getRoomGames(server);
        for (ServerMember member : ServerSnapshots.getMembers(server)) {
            // A lost connection only holds its seat.
            if (member.away()) continue;

            seen.add(member.account());
            count(member, roomGames.getOrDefault(member.room(), LiveConstants.LOBBY));
        }
    }

    /**
     * @param member A player.
     * @param game What it plays.
     */

    private void count(ServerMember member, String game) {
        games.merge(game, 1, Integer::sum);
        discs.merge(member.disc().name(), 1, Integer::sum);
    }

    /**
     * @return Players by game.
     */

    Map<String, Integer> getGames() {
        return games;
    }

    /**
     * @return Players by disc.
     */

    Map<String, Integer> getDiscs() {
        return discs;
    }

    /**
     * @return Rooms by state.
     */

    Map<String, Integer> getRoomStates() {
        return roomStates;
    }
}
