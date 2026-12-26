package com.openrac.server.controllers;

import com.openrac.common.net.packets.out.TimePacket;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.directory.Profile;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.party.ScorePings;
import com.openrac.server.game.session.NameReplica;
import com.openrac.server.game.session.Session;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finds a session by its id, for the datagrams that name theirs, and answers its clock. Sessions
 * are added on hello and removed on disconnect from any worker thread and looked up from the
 * datagram loops, so they sit in a concurrent map. Only a login takes this class's own monitor.
 */

public class SessionController {
    private static final Map<Integer, Session> sessions = new ConcurrentHashMap<>();

    /**
     * Registers a session that has said hello.
     * @param session The new session.
     */

    public static void add(Session session) {
        sessions.put(session.getId(), session);
    }

    /**
     * Forgets a session whose connection closed.
     * @param session The closed session.
     */

    public static void remove(Session session) {
        session.getDatagrams().setSecure(null);
        session.getClient().getMaps().replace(null);
        sessions.remove(session.getId());
    }

    /**
     * Binds an authenticated session to its player key, closing a replaced device's session.
     * Concurrent logins must agree which connection owns the key.
     * @param session Incoming authenticated connection.
     * @param profile Last verified public revision.
     * @param proof Verified proof including the replacement decision.
     * @return Whether the player can play on this device.
     */

    public static synchronized boolean claim(Session session, Profile profile, LoginProof.Proof proof) {
        // A connection logs in once, while it is there.
        if (!session.getPlayerKey().isEmpty() || !session.getChannel().isActive()) return false;

        for (Session other : sessions.values()) {
            // Unrelated players can keep their current sessions.
            if (!profile.root().equals(other.getPlayerKey())) continue;

            // The new device must explicitly authorize a takeover.
            if (!proof.replace()) return false;

            other.close();
        }

        // The directory may have named the account while the login was checked.
        Profile latest = NameReplica.getLog().getProfile(profile.root());

        session.identify(getLabel(latest == null ? profile : latest), profile.root(), proof.install(), profile.id());

        return true;
    }

    /**
     * Gives players the names the directory has for them now. An account can get its name after its
     * player logged in, or this server can learn it late. The rosters then show it to everybody.
     */

    public static void refreshNames() {
        List<Session> renamed = getSessions().stream().filter(SessionController::rename).toList();

        // Most changes are about players who are not here.
        if (renamed.isEmpty()) return;

        synchronized (PartyController.class) {
            renamed.stream().map(Session::getParty).filter(Objects::nonNull).distinct().forEach(Party::publishRoster);
            renamed.stream().filter(session -> session.getParty() == null).map(LobbyController::getMembers).distinct()
                    .forEach(members -> RosterController.publish(null, members));
        }
    }

    /**
     * Takes the class monitor, so a login cannot write an older name afterwards.
     * @param session A session.
     * @return Whether its account has another name than the session had.
     */

    private static synchronized boolean rename(Session session) {
        // A guest has no account.
        Profile profile = session.getPlayerKey().isEmpty() ? null : NameReplica.getLog().getProfile(session.getPlayerKey());

        // Without an entry the key's tag is all there is.
        if (profile == null || getLabel(profile).equals(session.getName())) return false;

        session.identify(getLabel(profile), session.getPlayerKey(), session.getInstallId(), session.getAccountId());
        Log.info("Session " + session.getId() + " is now called " + session.getName());

        return true;
    }

    /**
     * Answers a clock request with the client's own time and the server's.
     * @param session The session asking.
     * @param mark The client's time.
     * @param now The time, as Clock.now().
     */

    public static void answerClock(Session session, long mark, long now) {
        TimePacket reply = new TimePacket(mark, now);

        // Newer clients return the challenge, which measures the round trip.
        if (session.hasFilters()) reply.writeLong(session.getLatency().challenge(now));

        ScorePings.append(session, reply, now);
        session.send(reply);
    }

    /**
     * @param session A session.
     * @return Its id and name, as log lines name it.
     */

    public static String describe(Session session) {
        return "Session " + session.getId() + " (" + session.getName() + ")";
    }

    /**
     * @param held A session whose player asks for it back.
     * @return Whether another active login has already replaced its identity.
     */

    static boolean isReplaced(Session held) {
        return !held.getPlayerKey().isEmpty()
                && sessions.values().stream().anyMatch(session -> session != held && held.getPlayerKey().equals(session.getPlayerKey()));
    }

    /**
     * @param id A session id read from a datagram.
     * @return The session with the id, or null.
     */

    public static Session get(int id) {
        return sessions.get(id);
    }

    /**
     * @return Connected sessions and slots awaiting resume, once each.
     */

    public static List<Session> getSessions() {
        Set<Session> all = new LinkedHashSet<>(sessions.values());

        PartyController.getParties().forEach(party -> all.addAll(party.getMembers()));

        return List.copyOf(all);
    }

    /**
     * @return How many sessions are connected.
     */

    public static int getCount() {
        return sessions.size();
    }

    /**
     * @param profile A player's public profile.
     * @return The name others see: the one it chose with its tag, else its display name.
     */

    static String getLabel(Profile profile) {
        return profile.name().isEmpty() ? profile.getDisplayName() : profile.name() + " #" + profile.getTag();
    }
}
