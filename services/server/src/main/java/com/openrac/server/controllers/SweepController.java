package com.openrac.server.controllers;

import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.KickReason;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.relay.RelayStats;
import com.openrac.server.game.session.Presence;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.PartyConstants;
import com.openrac.server.system.constants.RelayConstants;
import com.openrac.server.system.constants.SessionConstants;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Once a second, gives up on everything that waited long enough: held seats, invitations, dropped
 * players, absent hosts and clients gone quiet. A sweep holds the membership lock, the monitor of
 * {@link PartyController}, from start to end.
 */

public class SweepController {
    private static long statsAt; // When the last statistics lines were logged.

    /**
     * Runs one sweep.
     * @param now The time, as Clock.now().
     */

    public static void sweep(long now) {
        synchronized (PartyController.class) {
            ReservationController.expire(now);
            ResumeController.expire(now);
            LobbyController.sweep(now);
            InviteController.expire(now);

            for (Session session : SessionController.getSessions()) session.getEvidence().expire(now);

            logStats(now);

            for (Party party : PartyController.getParties()) sweep(party, now);
        }
    }

    /**
     * Sweeps one party, stopping as soon as it has ended.
     * @param party The party.
     * @param now The time, as Clock.now().
     */

    private static void sweep(Party party, long now) {
        IntegrityController.check(party, now);

        // The vote may have ended this party.
        if (!PartyController.exists(party.getCode())) return;

        // Nobody could follow a host that stayed away.
        if (hasLostHost(party, now) && !HostController.takeOver(party)) return;

        long tick = System.nanoTime();

        // A host whose game stutters gives way, but only to somebody.
        if (party.getConduct().isHostUnstable(tick) && party.getSuccession().getNext() != null) HostController.takeOver(party);

        for (Session member : party.getMembers()) removeIdle(party, member, tick);

        // The last player may have been removed.
        if (!PartyController.exists(party.getCode())) return;

        for (Session member : party.getMembers()) checkPresence(party, member, now);
    }

    /**
     * Removes a member the creator's idle rule applies to, unless it moderates the server.
     * @param party The party.
     * @param member The member.
     * @param tick The time in nanoseconds.
     */

    private static void removeIdle(Party party, Session member, long tick) {
        // Staff may watch without playing.
        if (!party.getConduct().isIdle(member, tick) || RoleController.getRole(member).rank() >= Roles.MODERATOR.rank()) return;

        SanctionController.sendNotice(member, Action.KICK, "Game rules", "No input for 2 minutes.", Long.MAX_VALUE, true);
        MembershipController.eject(member, KickReason.HOST_IDLE);
    }

    /**
     * Closes the connection of a member gone quiet, or gives up the slot of one that dropped.
     * @param party The party.
     * @param member The member.
     * @param now The time, as Clock.now().
     */

    private static void checkPresence(Party party, Session member, long now) {
        Presence presence = member.getPresence();
        boolean resumes = member.getClient().canResume();

        // A client loading a map said it would be silent this long.
        if (!member.isAway() && presence.isLoading(now)) return;

        // Only resuming clients keep talking while they stand still.
        if (resumes && !member.isAway() && presence.isQuiet(now, SessionConstants.PARTY_IDLE_SECONDS)) {
            member.getMetrics().setDisconnect("PARTY_IDLE");
            Log.info(SessionController.describe(member) + " went quiet.");
            member.close();
        }

        // A client that promised TIME and sends nothing has hung or died.
        if (!resumes && member.getClient().hasKeepAlive() && presence.isQuiet(now, SessionConstants.KEEP_ALIVE_IDLE_SECONDS)) {
            member.getMetrics().setDisconnect("KEEP_ALIVE_TIMEOUT");
            TelemetryController.logEvent(EventKind.CRASH, member, party, "SUSPECTED_HANG", 0);
            Log.info(SessionController.describe(member) + " stopped sending, dropping it.");
            member.close();
        }

        // The party waits on a host's slot until the grace ends.
        if (!party.isHost(member) && presence.isGone(now, SessionConstants.RESUME_SECONDS)) MembershipController.leave(member);
    }

    /**
     * Logs what every party relayed, every few seconds rather than every sweep.
     * @param now The time, as Clock.now().
     */

    private static void logStats(long now) {
        // The operator sets how often.
        if (now - statsAt < RelayConstants.STATS_LOG_SECONDS * 1000L) return;

        statsAt = now;

        for (Party party : PartyController.getParties()) logStats(party);
    }

    /**
     * Logs what a party relayed since its last line, then each member that lost frames.
     * @param party The party.
     */

    private static void logStats(Party party) {
        RelayStats.Counts total = null;
        List<String> lossy = new ArrayList<>();

        for (Session member : party.getMembers()) {
            RelayStats.Counts counts = member.getRelay().getStats().take();

            // The first member's counts start the total.
            total = total == null ? counts : total.plus(counts);

            // Members that lost nothing need no line of their own.
            if (counts.getDropped() > 0) lossy.add(SessionController.describe(member) + " in party " + party.getCode() + ": " + counts.describe() + ".");
        }

        // A quiet party has nothing to report.
        if (total == null || total.isEmpty()) return;

        Log.info("Party " + party.getCode() + " (" + party.getFamily() + ", " + party.getState().name().toLowerCase(Locale.ROOT) + ", "
                + party.getMembers().size() + " members, " + party.getPlayers() + " players): " + total.describe() + ".");

        for (String line : lossy) Log.info(line);
    }

    /**
     * @param party A party.
     * @param now The time, as Clock.now().
     * @return Whether its host stayed away past the grace a dropped host gets, which is longer while
     * nobody is left to take over.
     */

    private static boolean hasLostHost(Party party, long now) {
        // A host that stays gone keeps its slot, like any member.
        if (!party.getSuccession().isPending()) return false;

        boolean empty = party.getMembers().stream().allMatch(Session::isAway);
        long grace = empty ? PartyConstants.EMPTY_PARTY_MILLIS : PartyConstants.HOST_GRACE_SECONDS * 1000L;

        return now - party.getHost().getPresence().getAwayAt() >= grace;
    }
}
