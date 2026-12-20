package com.openrac.server.chat;

import com.openrac.server.Session;
import com.openrac.utils.logger.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Server-local rooms shared across discs. Membership and message routing both run under
 * PartyController's lock, so a pending join cannot overhear both audiences.
 */

public final class LobbyRooms {
    private static final List<List<Session>> rooms = new ArrayList<>();
    private static final Map<Session, List<Session>> memberships = new HashMap<>();

    private LobbyRooms() {
    }

    static List<Session> members(Session session) {
        return memberships.getOrDefault(session, List.of());
    }

    /**
     * @param session Newly admitted to chat or back from a party.
     */

    public static void enter(Session session) {
        if (session.card() == null || session.getParty() != null || !session.getChannel().isActive() || memberships.containsKey(session)) return;

        List<Session> room = rooms.stream().filter(list -> list.size() < 32).findFirst().orElseGet(() -> {
            List<Session> created = new ArrayList<>();
            rooms.add(created);
            return created;
        });

        room.add(session);
        memberships.put(session, room);
        Log.debug("Lobby join session=" + session.getId() + " size=" + room.size());
        ChatRouter.roster(null, room);
    }

    /**
     * @param session Leaving for a party or disconnecting.
     */

    public static void leave(Session session) {
        List<Session> room = memberships.remove(session);
        if (room == null) return;

        room.remove(session);
        Log.debug("Lobby leave session=" + session.getId() + " size=" + room.size());
        if (room.isEmpty()) rooms.remove(room);
        else ChatRouter.roster(null, room);
    }
}
