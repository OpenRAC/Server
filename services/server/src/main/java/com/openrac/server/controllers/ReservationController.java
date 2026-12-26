package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.AdmissionStage;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.party.PartyListing;
import com.openrac.server.game.party.PartyPolicy;
import com.openrac.server.game.party.Passwords;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.PartyConstants;

import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Takes the requests of clients that know parties with a policy. A seat is held for a moment
 * before the client confirms it, and a password is checked off the event loop, so a request
 * can be overtaken by LEAVE or by a newer one: only the attempt still on record goes on. The held
 * seats and the attempts are guarded by the membership lock, the monitor of
 * {@link PartyController}; methods without a lock of their own are called with it held.
 */

public class ReservationController {
    private static final SecureRandom random = new SecureRandom();

    private static final Map<Session, Reservation> reservations = new LinkedHashMap<>();
    private static final Map<Session, Object> verifying = new LinkedHashMap<>(); // The attempt whose password is being checked.

    /**
     * Opens a party with a password, which is digested off this thread first.
     * @param session The session hosting.
     * @param name The sanitised name to list it under.
     * @param family The session's game family.
     * @param players The game slots its console fills.
     * @param size The game slots it asks for.
     * @param policy Who may join, and how.
     * @param secret The password.
     */

    public static void openLocked(Session session, String name, String family, int players, int size, PartyPolicy policy, String secret) {
        synchronized (PartyController.class) {
            cancel(session);

            Object attempt = new Object();
            String subject = session.getSubject();

            verifying.put(session, attempt);

            boolean started = Passwords.compute(session, () -> {
                PartyPolicy locked = policy.lock(secret);

                synchronized (PartyController.class) {
                    // LEAVE or a newer request cancelled this one.
                    if (!verifying.remove(session, attempt)) return;

                    // The player may have logged in meanwhile under a barred key.
                    if (subject.equals(session.getSubject())) open(session, name, family, players, size, locked);
                    else AdmissionController.refuse(session, Opcodes.Error.POLICY_CHANGED);
                }
            });

            // Too many passwords are being checked already.
            if (!started) {
                verifying.remove(session, attempt);
                AdmissionController.refuse(session, Opcodes.Error.TRY_LATER);
            }
        }
    }

    /**
     * Opens a party with a policy.
     * @param session The session hosting.
     * @param name The sanitised name to list it under.
     * @param family The session's game family.
     * @param players The game slots its console fills.
     * @param size The game slots it asks for.
     * @param policy Who may join, and how.
     */

    public static void open(Session session, String name, String family, int players, int size, PartyPolicy policy) {
        synchronized (PartyController.class) {
            // Password work can outlive the connection.
            if (!session.getChannel().isActive()) return;

            cancel(session);

            // It can also outlive the creator's admission score.
            if (!policy.admitsTrust(session)) {
                AdmissionController.refuse(session, Opcodes.Error.FILTERED);
                return;
            }

            // The creator passes its own rules and asks no faster than others.
            if (session.getParty() != null || !policy.allows(session.getCard()) || !AdmissionController.begin(session, Clock.now())) {
                AdmissionController.refuse(session, Opcodes.Error.TRY_LATER);
                return;
            }

            session.getClient().setPlayers(players);
            PartyController.open(session, name, family, size, policy);
        }
    }

    /**
     * Asks for a seat in the party with a code, or in the first public unlocked one with room.
     * @param session The session asking.
     * @param family The session's game family.
     * @param players The game slots its console fills.
     * @param code The party's code, empty to find one.
     * @param revision The party's revision as the client read it, 0 for unread.
     * @param secret The password it gave, empty for none.
     */

    public static void request(Session session, String family, int players, String code, int revision, String secret) {
        synchronized (PartyController.class) {
            verifying.remove(session);

            Party party = code.isEmpty() ? find(session, family, players) : PartyController.get(code);

            // A party that would not show itself is as good as gone.
            if (party == null || !party.getFamily().equals(family) || !AdmissionRules.isVisible(party, session)) {
                AdmissionController.refuse(session, Opcodes.Error.PARTY_NOT_FOUND);
                return;
            }

            // Asking in a loop would keep others out of the last seat.
            if (session.getParty() != null || !AdmissionController.begin(session, Clock.now())) {
                AdmissionController.refuse(session, Opcodes.Error.TRY_LATER);
                return;
            }

            cancel(session);

            int current = party.getSettings().getRevision();

            // The party is no longer what the player chose.
            if (revision != 0 && revision != current) {
                AdmissionController.refuse(session, Opcodes.Error.POLICY_CHANGED);
                return;
            }

            Reservation seat = new Reservation(party, players, current, session.getSubject(), null, 0, 0);
            Passwords password = party.getSettings().getPolicy().password();

            // Most parties have no lock to wait for.
            if (password == null) reserve(session, seat, null);
            else verify(session, seat, password, secret);
        }
    }

    /**
     * @param session The session looking for a match.
     * @param family The session's game family.
     * @param players The game slots its console fills.
     * @return The oldest party that would take it, a waiting one before a running one, or null.
     */

    private static Party find(Session session, String family, int players) {
        Party running = null;

        for (Party party : PartyController.getParties()) {
            // Only a public party on a map everybody has can take it.
            if (!party.getFamily().equals(family) || party.getSettings().getPolicy().isHidden() || party.getSettings().getMap().isCustom()) continue;

            if (AdmissionRules.check(party, session, players, AdmissionStage.ASKING) != null) continue;

            // The oldest room that waits wins, then the oldest that runs.
            if (party.getState() == MatchState.STAGING) return party;
            else if (running == null) running = party;
        }

        return running;
    }

    /**
     * Checks a party's password off this thread, then goes on with the request.
     * @param session The session asking.
     * @param seat The seat it asks for.
     * @param password The party's password.
     * @param secret The password it gave.
     */

    private static void verify(Session session, Reservation seat, Passwords password, String secret) {
        Object attempt = new Object();

        verifying.put(session, attempt);

        password.verify(session, secret, error -> {
            synchronized (PartyController.class) {
                // LEAVE or a newer request cancelled this one.
                if (verifying.remove(session, attempt)) reserve(session, seat, error);
            }
        });
    }

    /**
     * Takes an invitation or joins a friend, whose party is checked like any other but for its
     * password.
     * @param session The session asking.
     * @param inviter The player whose party it is.
     * @param players The game slots the session's console fills.
     */

    static void follow(Session session, Session inviter, int players) {
        Party party = inviter.getParty();

        // Asking in a loop would keep others out of the last seat.
        if (session.getParty() != null || !AdmissionController.begin(session, Clock.now())) {
            AdmissionController.refuse(session, Opcodes.Error.TRY_LATER);
            return;
        }

        cancel(session);

        Reservation seat = new Reservation(party, players, party.getSettings().getRevision(), session.getSubject(), inviter, 0, 0);

        // The session was told already.
        if (!isAvailable(session, seat)) return;

        OutgoingPacket game = new OutgoingPacket(Packets.INVITE.ordinal(), Opcodes.InviteReply.GAME.ordinal());

        game.append(PartyListing.serialize(party, session, players, Clock.now()));
        session.send(game);
        reserve(session, seat, null);
    }

    /**
     * Holds a seat until the client confirms it.
     * @param session The session asking.
     * @param seat The seat.
     * @param error What the password check found, or null.
     */

    private static void reserve(Session session, Reservation seat, Opcodes.Error error) {
        // The password check can outlive the connection.
        if (!session.getChannel().isActive()) return;

        // A wrong password holds no seat.
        if (error != null) {
            AdmissionController.refuse(session, error);
            return;
        }

        // The session was told already.
        if (!isAvailable(session, seat)) return;

        long token = random.nextLong();
        PartyPacket reply = new PartyPacket(Opcodes.Party.RESERVED);

        reservations.put(session, seat.hold(token, Clock.now() + PartyConstants.RESERVATION_MILLIS));
        reply.writeLong(token);
        session.send(reply);

        Log.debug("Reservation session=" + session.getId() + " party=" + seat.party.getCode() + " players=" + seat.players);
    }

    /**
     * Turns a held seat into membership.
     * @param session The session confirming.
     * @param token The token it was given for the seat.
     * @param now The time, as Clock.now().
     */

    public static void confirm(Session session, long token, long now) {
        synchronized (PartyController.class) {
            Reservation seat = reservations.get(session);
            boolean expired = seat != null && seat.until <= now;

            // A late confirmation gives the seat up, a wrong token does not.
            if (expired) reservations.remove(session);

            // Nothing is held for this token.
            if (seat == null || expired || seat.token != token) {
                AdmissionController.refuse(session, Opcodes.Error.RESERVATION_EXPIRED);
                return;
            }

            reservations.remove(session);

            // An invitation only leads to a player who is still there.
            if (seat.inviter != null && !InviteController.canLead(seat.inviter, session, seat.party)) {
                AdmissionController.refuse(session, Opcodes.Error.PARTY_NOT_FOUND);
                return;
            }

            // The session was told already.
            if (!isAvailable(session, seat)) return;

            session.getClient().setPlayers(seat.players);
            MembershipController.add(session, seat.party);
        }
    }

    /**
     * Gives up a held seat and any password check on its way.
     * @param session The session.
     * @return Whether there was either.
     */

    static boolean cancel(Session session) {
        boolean checking = verifying.remove(session) != null;

        return reservations.remove(session) != null || checking;
    }

    /**
     * Gives up the seats nobody confirmed and those of parties that ended.
     * @param now The time, as Clock.now().
     */

    static void expire(long now) {
        reservations.entrySet().removeIf(entry -> {
            Reservation seat = entry.getValue();

            // It can still be confirmed.
            if (now < seat.until && PartyController.get(seat.party.getCode()) == seat.party) return false;

            Log.info("Reservation expired session=" + entry.getKey().getId() + " party=" + seat.party.getCode());

            return true;
        });
    }

    /**
     * Checks a seat again, telling the session when it is gone.
     * @param session The session asking.
     * @param seat The seat.
     * @return Whether nothing changed and the party still takes the session.
     */

    private static boolean isAvailable(Session session, Reservation seat) {
        // The party, its settings and the player must be unchanged since.
        if (session.getParty() != null || PartyController.get(seat.party.getCode()) != seat.party || seat.revision != seat.party.getSettings().getRevision()
                || !seat.subject.equals(session.getSubject())) {
            AdmissionController.refuse(session, Opcodes.Error.POLICY_CHANGED);
            return false;
        }

        ErrorPacket refusal = AdmissionRules.check(seat.party, session, seat.players, AdmissionStage.GRANTED);

        // Keep the original detail for the client alone.
        if (refusal != null) AdmissionController.refuse(session, refusal);

        return refusal == null;
    }

    /**
     * Counts the players a party holds seats for.
     * @param party The party.
     * @param except The session asking, whose own seat does not count against it.
     * @param now The time, as Clock.now().
     * @return The players.
     */

    public static int getReserved(Party party, Session except, long now) {
        int players = 0;

        for (Map.Entry<Session, Reservation> entry : reservations.entrySet()) {
            Reservation seat = entry.getValue();

            // A seat from before the party changed will not be taken.
            if (seat.party == party && entry.getKey() != except && seat.until > now && seat.revision == party.getSettings().getRevision())
                players += seat.players;
        }

        return players;
    }

    /**
     * A seat asked for or held, bound to one player and to the party as it was then.
     * @param party The party.
     * @param players The game slots the player's console fills.
     * @param revision The party's revision when it asked.
     * @param subject Who asked.
     * @param inviter The player who led it there, or null.
     * @param token What the client confirms the seat with, once it is held.
     * @param until When the seat is given up, as Clock.now().
     */

    private record Reservation(Party party, int players, int revision, String subject, Session inviter, long token, long until) {
        /**
         * @param token What the client confirms the seat with.
         * @param until When the seat is given up, as Clock.now().
         * @return The same seat, held.
         */

        private Reservation hold(long token, long until) {
            return new Reservation(party, players, revision, subject, inviter, token, until);
        }
    }
}
