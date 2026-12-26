package com.openrac.server.controllers;

import io.netty.channel.Channel;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.AdmissionStage;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.party.PartySerializer;
import com.openrac.server.game.session.ClientProfile;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.session.SessionOffers;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.SessionConstants;

import java.util.LinkedHashMap;

/**
 * Keeps the place of a player whose connection dropped and gives it back to the connection that
 * proves it is the same player. The players who dropped out of a public room are guarded by the
 * membership lock, the monitor of {@link PartyController}, which every method here holds or is
 * called with.
 */

public class ResumeController {
    private static final LinkedHashMap<Integer, Session> awayLobby = new LinkedHashMap<>(); // By session id, oldest drop first.

    /**
     * Handles a dropped connection. A client that comes back keeps its slot, and the others are
     * told; any other leaves as it always did.
     * @param session The session whose connection went.
     * @param now The time of the drop, as Clock.now().
     */

    public static void suspend(Session session, long now) {
        synchronized (PartyController.class) {
            ReservationController.cancel(session);

            boolean lobby = session.getClient().canReconnect() && !LobbyController.getMembers(session).isEmpty();
            Party party = session.getParty();

            LobbyController.leave(session);

            // A player in a public room can come back to it.
            if (party == null && lobby) {
                session.getPresence().leave(now);
                awayLobby.put(session.getId(), session);

                // The oldest drop makes room for the newest.
                if (awayLobby.size() > SessionConstants.MAX_AWAY_LOBBY) awayLobby.pollFirstEntry();

                return;
            }

            // In no party, or one with no way back.
            if (party == null || !session.getClient().canResume()) {
                MembershipController.leave(session, Participation.AWAY);
                return;
            }

            party.getMatch().suspend(session, now);
            session.getPresence().leave(now);
            party.broadcast(new PartyPacket(session.getId(), false));

            Log.info(SessionController.describe(session) + " dropped out of party " + party.getCode() + "; its slot waits.");
        }
    }

    /**
     * Takes a session back: the connection that proved it moves onto the old session, which keeps
     * its id, its party and its slot. The session the new connection made for itself is dropped.
     * @param fresh The session of the connection asking.
     * @param code The party's join code, empty for a public room.
     * @param id The id of the session to take back.
     * @param token That session's resume token.
     * @param received How many RELAY packets the client got, or -1 for one that does not count.
     * @return The session taken back, or null when it was refused.
     */

    public static Session resume(Session fresh, String code, int id, long token, int received) {
        synchronized (PartyController.class) {
            Party party = PartyController.get(code);
            boolean anonymous = fresh.getCard() == null && fresh.getInstallId().isEmpty() && fresh.getAccountId() == 0;

            // A client not logged in again relies on its secure link alone.
            if (fresh.getClient().canReconnect() && anonymous) return reconnect(fresh, code, party, id, token, received);

            return resume(fresh, party, id, token);
        }
    }

    /**
     * Takes back the session of a client that did not log in again. Both secure links and the
     * token are verified before any identity or slot moves.
     * @param fresh The session of the connection asking.
     * @param code The party's join code, empty for a public room.
     * @param party The party with that code, or null.
     * @param id The id of the session to take back.
     * @param token That session's resume token.
     * @param received How many RELAY packets the client got, or -1 for one that does not count.
     * @return The session taken back, or null when it was refused.
     */

    private static Session reconnect(Session fresh, String code, Party party, int id, long token, int received) {
        Session held = code.isEmpty() ? findInLobby(id) : findMember(party, id);

        // A stranger is not told which part was wrong.
        if (held == null || !canReconnect(fresh, held, party, token)) return null;

        awayLobby.remove(id);
        LobbyController.leave(held);
        move(fresh, held, received);

        GreetingController.greet(held);
        held.send(SessionOffers.createReconnect(held, received >= 0));
        SecureLink.offer(held);
        MapController.welcome(held);

        // It goes back to where it was.
        if (party == null) LobbyController.enter(held);
        else rejoin(held, party);

        return held;
    }

    /**
     * Takes back the session of a client that logged in again first.
     * @param fresh The session of the connection asking.
     * @param party The party it asks for, or null.
     * @param id The id of the session to take back.
     * @param token That session's resume token.
     * @return The session taken back, or null when it was refused.
     */

    private static Session resume(Session fresh, Party party, int id, long token) {
        // A new connection is in no party; the party may be gone.
        if (!AdmissionRules.isAdmitted(fresh) || fresh.getParty() != null || party == null) return null;

        Session held = findMember(party, id);

        // A stranger is not told which part was wrong.
        if (held == null || !canResume(fresh, held, party, token)) return null;

        held.getAccess().setUnlocked(fresh.getAccess().isUnlocked());

        // The party's rules read the card the player has now.
        if (fresh.hasFilters() || party.getSettings().getPolicy().restrictsCard()) held.setCard(fresh.getCard());

        move(fresh, held, SessionConstants.NO_PACKET_COUNT);
        LobbyController.leave(fresh);

        // The connection now knows this session by its old id.
        held.getClient().setExtensions(fresh.getClient().getExtensions());
        GreetingController.greet(held);

        boolean chats = fresh.canChat() && held.canChat();

        // A connection without chat has no card to show.
        if (!chats) held.setCard(null);

        held.send(SessionOffers.createResume(held, chats, fresh.hasFilters()));

        // Datagrams resume only for the same player on the same install.
        if (chats && fresh.getPlayerKey().equals(held.getPlayerKey()) && fresh.getInstallId().equals(held.getInstallId())) SecureLink.offer(held);

        // Its own ticket replaces that of the new connection's login.
        MapController.welcome(held);
        rejoin(held, party);

        Log.info(SessionController.describe(held) + " came back to party " + party.getCode() + ".");

        return held;
    }

    /**
     * @param id A session id.
     * @return The session that dropped out of a public room, or one still connected, or null.
     */

    private static Session findInLobby(int id) {
        Session held = awayLobby.get(id);

        // The client can be back before the drop was noticed.
        return held == null ? SessionController.get(id) : held;
    }

    /**
     * @param party A party, or null.
     * @param id A session id.
     * @return The member with that id, or null.
     */

    private static Session findMember(Party party, int id) {
        // The party may have ended meanwhile.
        if (party == null) return null;

        for (Session member : party.getMembers()) if (member.getId() == id) return member;

        return null;
    }

    /**
     * Moves the old session onto the new connection and forgets the session made for that one.
     * @param fresh The session of the connection asking.
     * @param held The session it takes back.
     * @param received How many RELAY packets the client got, or -1 for one that does not count.
     */

    private static void move(Session fresh, Session held, int received) {
        ReservationController.cancel(fresh);
        SessionController.remove(fresh);

        // Back before the drop was noticed, so the old connection is stale.
        Channel stale = held.rebind(fresh.getChannel(), received);

        held.getAccess().refresh();
        SessionController.add(held);
        stale.close();
    }

    /**
     * Tells a returning member about its party, then the others that it is back.
     * @param held The session taken back.
     * @param party Its party.
     */

    private static void rejoin(Session held, Party party) {
        held.send(new PartyPacket(Opcodes.Party.INFO, PartySerializer.serializeInfo(party)));
        MapController.describe(held, party);
        MembershipController.sendSlots(party, null);
        party.resume(held);
        party.publishRoster();

        for (Session member : party.getMembers()) if (member != held) member.send(new PartyPacket(held.getId(), true));
    }

    /**
     * Gives up on players of the public rooms who stayed away too long.
     * @param now The time, as Clock.now().
     */

    static void expire(long now) {
        awayLobby.values().removeIf(session -> session.getPresence().isGone(now, SessionConstants.RESUME_SECONDS));
    }

    /**
     * @param fresh The session of the connection asking.
     * @param held The session it asks for.
     * @param party The party it was in, or null for a public room.
     * @param token The token it gave.
     * @return Whether the same client asks, over a link as good as the old one, for a session the
     * server's and the party's rules still admit.
     */

    private static boolean canReconnect(Session fresh, Session held, Party party, long token) {
        // The session must be as the client left it.
        if (fresh == held || !held.getClient().canReconnect() || held.getParty() != party || fresh.getParty() != null) return false;

        // The new link must be secure and the old one logged in.
        if (!AdmissionRules.isSecure(fresh) || !held.canChat() || held.getCard() == null || !isSameClient(fresh.getClient(), held.getClient())) return false;

        // Only the token keeps a stranger out, and only for a while.
        if (!held.getPresence().isResumedBy(token) || held.getPresence().isGone(Clock.now(), SessionConstants.RESUME_SECONDS)) return false;

        // The player may have logged in elsewhere or been banned.
        if (SessionController.isReplaced(held) || !AdmissionRules.isAdmitted(held) || isRefused(fresh, held)) return false;

        return party == null || AdmissionRules.check(party, held, held.getPlayers(), getStage(party, held)) == null;
    }

    /**
     * @param fresh What the new connection says of its client.
     * @param held What the old one said.
     * @return Whether both describe the same client.
     */

    private static boolean isSameClient(ClientProfile fresh, ClientProfile held) {
        return fresh.canReadSlots() && fresh.getGame() == held.getGame() && fresh.getProtocol() == held.getProtocol() && fresh.getWidth() == held.getWidth()
                && fresh.getExtensions() == held.getExtensions() && fresh.hasDataChecks() == held.hasDataChecks();
    }

    /**
     * @param fresh The session of the connection asking.
     * @param held The session it asks for.
     * @param party The party it was in.
     * @param token The token it gave.
     * @return Whether the same player asks, whom the server's and the party's rules still admit.
     */

    private static boolean canResume(Session fresh, Session held, Party party, long token) {
        // Compared whole: only the token keeps a stranger out of the slot.
        if (!held.getPresence().isResumedBy(token)) return false;

        // Its party plays another game.
        if (held.getClient().getGame() != fresh.getClient().getGame()) return false;

        // A newer slot is not given back to an older connection.
        if (held.getClient().canReconnect() && !fresh.getClient().canReconnect() || isRefused(fresh, held)) return false;

        // Held slots retain the original account and player key.
        if (held.getAccountId() != fresh.getAccountId() || !held.getPlayerKey().equals(fresh.getPlayerKey())
                || !held.getInstallId().equals(fresh.getInstallId())) return false;

        // The new connection must know enough and be in time.
        if (held.hasFilters() && !fresh.hasFilters() || held.getPresence().isGone(Clock.now(), SessionConstants.RESUME_SECONDS)) return false;

        return AdmissionRules.check(party, fresh, held.getPlayers(), getStage(party, held)) == null;
    }

    /**
     * Checks the sanctions of the player who held the session, answering a banned one.
     * @param fresh The session of the connection asking.
     * @param held The session it asks for.
     * @return Whether it was refused.
     */

    private static boolean isRefused(Session fresh, Session held) {
        return SanctionController.refuseBanned(fresh.getChannel(), fresh.hasAdminProtocol(), held.getAccountId(), held.getPlayerKey(), held.getInstallId(), held.getName(), false);
    }

    /**
     * @param party The party.
     * @param held The session that takes its seat back.
     * @return How the party's rules see it.
     */

    private static AdmissionStage getStage(Party party, Session held) {
        return party.getCreator().is(held) ? AdmissionStage.REOPENING : AdmissionStage.RESUMING;
    }
}
