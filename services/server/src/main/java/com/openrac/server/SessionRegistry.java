package com.openrac.server;

import com.openrac.server.party.PartyController;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.identity.Login;

import java.util.Map;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finds a session by its id, for the datagrams that name theirs. Sessions are added on hello and
 * removed on disconnect from any worker thread, and looked up from the datagram loop.
 */

public class SessionRegistry {
    private static final Map<Integer, Session> sessions = new ConcurrentHashMap<>();

    /**
     * Registers a session that has said hello.
     * @param session The new session.
     */

    public static void add(Session session) {
        sessions.put(session.getId(), session);
    }

    /**
     * Binds an authenticated session to its player key, closing a replaced device's session.
     * @param session Incoming authenticated connection.
     * @param profile Last verified public revision.
     * @param proof Verified proof including the replacement decision.
     * @return Whether the player can play on this device.
     */

    public static synchronized boolean claim(Session session, Profile profile, Login.Proof proof) {
        // Concurrent logins must agree which connection owns the key.
        if (!session.getPlayerKey().isEmpty() || !session.getChannel().isActive()) return false;

        for (Session other : sessions.values()) {
            // Unrelated players can keep their current sessions.
            if (!profile.root().equals(other.getPlayerKey())) continue;

            // The new device must explicitly authorize a takeover.
            if (!proof.replace()) return false;

            other.close();
        }

        // Players without a chosen name show their display name.
        String label = profile.name().isEmpty() ? profile.display() : profile.name() + " #" + profile.tag();

        session.identify(label, profile.root(), proof.install(), profile.id());
        return true;
    }

    /**
     * Forgets a session whose connection closed.
     * @param session The closed session.
     */

    public static void remove(Session session) {
        session.setDatagrams(null);
        sessions.remove(session.getId());
    }

    /**
     * @param id A session id read from a datagram.
     * @return The session with the id, or null.
     */

    public static Session get(int id) {
        return sessions.get(id);
    }

    /** @return Whether another active login has already replaced a held identity. */
    public static boolean replaced(Session held) {
        return !held.getPlayerKey().isEmpty() && sessions.values().stream()
                .anyMatch(s -> s != held && held.getPlayerKey().equals(s.getPlayerKey()));
    }

    /** @return Connected sessions and slots awaiting resume, once each. */

    public static List<Session> members() {
        Set<Session> all = new LinkedHashSet<>(sessions.values());
        PartyController.parties().forEach(party -> all.addAll(party.getMembers()));
        return List.copyOf(all);
    }

    /**
     * @return How many sessions are connected.
     */

    public static int getCount() {
        return sessions.size();
    }
}
