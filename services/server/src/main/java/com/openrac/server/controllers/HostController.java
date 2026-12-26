package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;

import java.util.List;
import java.util.Locale;

/**
 * Runs what only a party's host may say, and moves the role on when the host is gone. Everything
 * holds the membership lock, the monitor of {@link PartyController}; methods without a lock of
 * their own are called with it held.
 */

public class HostController {
    /**
     * Passes the role on from a new host that cannot take it.
     * @param session The session asking.
     */

    public static void decline(Session session) {
        synchronized (PartyController.class) {
            Party party = requireHost(session);

            // Only the host has the role to give back.
            if (party == null) return;

            party.getSuccession().decline(session);
            takeOver(party);
        }
    }

    /**
     * Finds the party a session hosts, telling the session when there is none.
     * @param session The session asking.
     * @return Its party, or null when it is in none or does not host it.
     */

    static Party requireHost(Session session) {
        Party party = session.getParty();

        // Leaving and asking can cross on the way.
        if (party == null) {
            session.send(new ErrorPacket(Opcodes.Error.NOT_IN_PARTY));
            return null;
        }

        // The host speaks for its party.
        if (!party.isHost(session)) {
            session.send(new ErrorPacket(Opcodes.Error.NOT_HOST));
            return null;
        }

        return party;
    }

    /**
     * Makes the next host take over, or, with nobody who can, ends the party.
     * @param party A party whose host is gone or declined.
     * @return Whether the party goes on.
     */

    static boolean takeOver(Party party) {
        Session next = party.getSuccession().getNext();

        // Nobody could host it.
        if (next == null) {
            end(party);
            return false;
        }

        int epoch = party.changeHost(next);

        TelemetryController.logEvent(EventKind.HOST_MIGRATION, next, party, "SUCCESSOR", 0);
        EvidenceController.logEvent(party.getMembers(), Opcodes.Party.HOST_CHANGED, next.getId(), epoch);
        party.broadcast(new PartyPacket(next.getId(), epoch));
        party.publishRoster();
        BotController.offer(next);

        Log.info(SessionController.describe(next) + " took over party " + party.getCode() + " in slot " + party.getSlot(next) + " (epoch " + epoch + ").");

        return true;
    }

    /**
     * Ends a party no member can host.
     * @param party The party.
     */

    private static void end(Party party) {
        // Players left in a running match go on by themselves.
        if (party.getState() == MatchState.STARTED && !party.getMembers().isEmpty())
            TelemetryController.logEvent(EventKind.OFFLINE_CONVERSION, party.getHost(), party, "NO_SUCCESSOR", 0);

        TelemetryController.logEvent(EventKind.ROOM, party.getHost(), party, "ENDED", 0);
        PartyController.close(party);

        Log.info("Party " + party.getCode() + " ended: nobody could host it.");
    }

    /**
     * Takes the host's word on who follows it.
     * @param session The session asking.
     * @param successors The session ids that may follow, the first choice first.
     */

    public static void setSuccessors(Session session, List<Integer> successors) {
        synchronized (PartyController.class) {
            Party party = requireHost(session);

            // Only the host has the say.
            if (party != null) party.getSuccession().setSuccessors(successors);
        }
    }

    /**
     * Takes the host's word on its match: staging, or started and whether newcomers may still join.
     * @param session The session asking.
     * @param state The match's state.
     * @param open Whether a started match takes newcomers.
     */

    public static void setState(Session session, MatchState state, boolean open) {
        synchronized (PartyController.class) {
            Party party = requireHost(session);

            // Only the host has a match to report.
            if (party == null) return;

            // A repeated state changes nothing worth a line.
            if (party.getState() == state) {
                party.setState(state, open);
                return;
            }

            Log.info("Party " + party.getCode() + " is " + state.name().toLowerCase(Locale.ROOT) + (open ? ", taking newcomers." : "."));
            TelemetryController.logEvent(EventKind.ROOM, session, party, state.name(), 0);
            EvidenceController.logEvent(party.getMembers(), Opcodes.Party.STATE, session.getId(), state.ordinal());

            party.setState(state, open);
            RoleController.sendRoster(party.getMembers());

            // Issue the initial ballot before the next sweep.
            if (state == MatchState.STARTED) IntegrityController.check(party, Clock.now());
        }
    }
}
