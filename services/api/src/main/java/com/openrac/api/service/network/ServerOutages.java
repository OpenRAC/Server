package com.openrac.api.service.network;

import com.openrac.common.net.packets.model.servers.ServerSnapshot;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Remembers servers that vanished. A server that registers again gets a new number, so it is known by
 * its name and address. Only the poller uses it.
 */

final class ServerOutages {
    private final Map<Integer, String> registered = new HashMap<>();
    private final Set<String> missing = new HashSet<>();

    /**
     * Compares the servers now with the ones before.
     * @param servers Every registered server.
     */

    void update(List<ServerSnapshot> servers) {
        Set<Integer> present = new HashSet<>();
        for (ServerSnapshot server : servers) {
            String identity = String.join("/", server.region(), server.name(), server.host(), Integer.toString(server.port()));
            present.add(server.id());
            registered.put(server.id(), identity);
            missing.remove(identity);
        }

        registered.entrySet().removeIf(entry -> {
            if (present.contains(entry.getKey())) return false;

            // It may already be back under another number.
            if (present.stream().noneMatch(id -> entry.getValue().equals(registered.get(id)))) missing.add(entry.getValue());
            return true;
        });
    }

    /**
     * Starts over.
     */

    void clear() {
        registered.clear();
        missing.clear();
    }

    /**
     * @return How many servers vanished and have not come back.
     */

    int count() {
        return missing.size();
    }
}
