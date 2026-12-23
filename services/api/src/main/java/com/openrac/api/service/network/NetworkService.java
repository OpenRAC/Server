package com.openrac.api.service.network;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.HubConstants;
import com.openrac.api.utils.ServerSnapshots;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What the hub last said about the network. The poller replaces it, every request reads it.
 */

public final class NetworkService {
    private final ServerOutages outages = new ServerOutages();
    private volatile NetworkSnapshot snapshot = new NetworkSnapshot("", List.of(), List.of(), List.of());
    private volatile long heard; // Zero once the hub stops answering.
    private volatile int missingServers;

    /**
     * Forgets which servers were up, since a restarted hub numbers them anew.
     */

    public void forgetServers() {
        outages.clear();
    }

    /**
     * Notes which servers came and went since the last snapshot.
     */

    public void updateOutages() {
        outages.update(snapshot.servers());
        missingServers = outages.count();
    }

    /**
     * Treats the hub as unreachable until its next answer.
     */

    public void disconnect() {
        heard = 0;
    }

    /**
     * @return Whether the hub answered lately.
     */

    public boolean isOnline() {
        return heard > System.currentTimeMillis() - HubConstants.SILENCE;
    }

    /**
     * @return Whether the last request reached the hub, however long ago it was.
     */

    public boolean isConnected() {
        return heard != 0;
    }

    /**
     * @return How many people play, each counted once per connection and the lobby's by account.
     */

    int countPlayers() {
        NetworkSnapshot current = snapshot;
        Set<Long> seen = new HashSet<>();
        int count = 0;
        for (ServerSnapshot server : current.servers()) {
            for (ServerMember member : ServerSnapshots.getMembers(server)) {
                // A lost connection only holds its seat.
                if (member.away()) continue;

                count++;
                seen.add(member.account());
            }
        }
        // Joining a server keeps the hub login, so skip those.
        for (ServerMember login : current.logins()) if (seen.add(login.account())) count++;
        return count;
    }

    /**
     * @return How many rooms are open.
     */

    int countRooms() {
        return snapshot.servers().stream().mapToInt(server -> ServerSnapshots.getRooms(server).size()).sum();
    }

    /**
     * @return How many servers vanished and have not come back.
     */

    int countMissingServers() {
        return missingServers;
    }

    /**
     * @return Everything the hub last said.
     */

    NetworkSnapshot getSnapshot() {
        return snapshot;
    }

    /**
     * @return The registered servers.
     */

    public List<ServerSnapshot> getServers() {
        return snapshot.servers();
    }

    /**
     * Refuses the request while the hub is unreachable, or when the server is gone.
     * @param id A server's registration.
     * @return The server.
     */

    public ServerSnapshot getServer(long id) {
        // The wire carries registrations as an int.
        if (id > Integer.MAX_VALUE) throw ApiException.invalid();

        requireOnline();
        return getServers().stream().filter(server -> server.id() == id).findFirst().orElseThrow(ApiException::missing);
    }

    /**
     * Refuses the request while the hub is unreachable.
     */

    void requireOnline() {
        if (!isOnline()) throw ApiException.unavailable();
    }

    /**
     * @param id A server's registration, perhaps an old one.
     * @return Its name, or what is left to say once it is gone.
     */

    String getServerName(int id) {
        return getServers().stream().filter(server -> server.id() == id).findFirst().map(ServerSnapshots::getLabel).orElse("Server " + id);
    }

    /**
     * @param snapshot The hub's latest answer.
     * @param now When it arrived.
     */

    public void setSnapshot(NetworkSnapshot snapshot, long now) {
        this.snapshot = snapshot;
        heard = now;
    }
}
