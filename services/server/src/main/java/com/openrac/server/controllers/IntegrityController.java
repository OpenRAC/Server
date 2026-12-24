package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.integrity.IntegrityRound;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.party.KickReason;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.IntegrityConstants;

/**
 * Runs the votes on game data and acts on what they find. A vote is retired by the relay and by
 * final results too, so it holds the membership lock, the monitor of {@link PartyController}, and
 * then the party's own.
 */

public class IntegrityController {
    /**
     * Passes on what a member reports of another, which needs only the party's own lock.
     * @param session The session reporting.
     * @param opcode The kind of report.
     * @param payload The rest of the report.
     */

    public static void observe(Session session, int opcode, InputBuffer payload) {
        Party party = session.getParty();

        // A report can cross a departure.
        if (party != null) party.getConduct().observe(session, opcode, payload);
    }

    /**
     * Notes that a client finished loading its map, which shortens the first reply's deadline.
     * @param session The session.
     * @param now The time, as Clock.now().
     */

    public static void ready(Session session, long now) {
        synchronized (PartyController.class) {
            Party party = session.getParty();

            // A menu load can finish after leaving the party.
            if (party != null) party.getMatch().ready(session, now);
        }
    }

    /**
     * Takes a console's digest answer and resolves the vote if it is complete.
     * @param session The session answering, on its own connection.
     * @param match The match's vote generation.
     * @param round The challenge's number.
     * @param digests The digest every disc shares, then the disc's own.
     * @param now The time, as Clock.now().
     */

    public static void answer(Session session, int match, int round, byte[] digests, long now) {
        synchronized (PartyController.class) {
            Party party = session.getParty();

            // A reply may cross a room closure.
            if (party == null) return;

            synchronized (party) {
                IntegrityRound vote = party.getMatch().getIntegrity();

                // Stale, duplicate or unexpected answers are logged and ignored.
                if (vote == null || !vote.answer(session, match, round, digests, now)) {
                    Log.warning("Integrity drop session=" + session.getId() + " match=" + match + " round=" + round + ".");
                    return;
                }

                party.getMatch().ready(session, now);
                Log.info("Integrity reply session=" + session.getId() + " slot=" + party.getSlot(session) + " match=" + match + " round=" + round + ".");
                check(party, now);
            }
        }
    }

    /**
     * Resolves a whole vote before removing anybody. A bad host ends the match without election.
     * @param party The party whose vote may be complete.
     * @param now The time, as Clock.now().
     */

    static void check(Party party, long now) {
        check(party, now, IntegrityConstants.ENFORCE_INTEGRITY);
    }

    /**
     * Resolves a vote as above, or only reports it.
     * @param party The party whose vote may be complete.
     * @param now The time, as Clock.now().
     * @param enforce Whether a mismatch or a tie removes anybody.
     */

    static void check(Party party, long now, boolean enforce) {
        synchronized (PartyController.class) {
            synchronized (party) {
                IntegrityRound vote = party.getMatch().getIntegrity();

                // No match is running a vote.
                if (vote == null) return;

                IntegrityRound.Result result = vote.poll(party, now);

                // The vote is still open.
                if (result == null) return;

                // The round has logged the digests already.
                if (!enforce) result = result.withoutVerdict();

                Session host = party.getHost();

                // A tie or an unreliable host leaves nobody to play with.
                if (result.tie() || result.mismatched().contains(host) || result.skipped().contains(host)) {
                    end(party, result);
                    return;
                }

                for (Session member : party.getMembers()) remove(member, result);

                vote.release();
            }
        }
    }

    /**
     * Removes a member whose data differs, or who kept leaving the check unanswered.
     * @param member The member.
     * @param result The vote's result.
     */

    private static void remove(Session member, IntegrityRound.Result result) {
        // A client that never answers proves nothing about its data.
        if (result.skipped().contains(member)) {
            member.send(new ErrorPacket(Opcodes.Error.GAME_DATA, IntegrityConstants.CHECK_REQUIRED));
            MembershipController.eject(member, KickReason.INTEGRITY_MISSING);

            return;
        }

        // Its own data differs from everybody else's.
        if (result.mismatched().contains(member)) {
            member.send(new ErrorPacket(Opcodes.Error.GAME_DATA, IntegrityConstants.OWN_MISMATCH));
            MembershipController.eject(member, KickReason.INTEGRITY_MISMATCH);
        }
    }

    /**
     * Ends the match of a vote that names no side to trust.
     * @param party The party.
     * @param result The vote's result.
     */

    private static void end(Party party, IntegrityRound.Result result) {
        Session host = party.getHost();
        boolean badHost = result.mismatched().contains(host);

        for (Session member : party.getMembers()) {
            // Missing a required check never implies a mismatched digest.
            if (result.skipped().contains(member)) member.send(new ErrorPacket(Opcodes.Error.GAME_DATA, IntegrityConstants.CHECK_REQUIRED));
            else if (result.tie() || badHost) member.send(new ErrorPacket(Opcodes.Error.GAME_DATA, IntegrityConstants.PARTY_MISMATCH));
            else if (result.mismatched().contains(member)) member.send(new ErrorPacket(Opcodes.Error.GAME_DATA, IntegrityConstants.OWN_MISMATCH));
        }

        // The next players to join this host should know.
        if (badHost) ServerModeration.local.flagHost(host);

        Log.warning("Integrity end party=" + party.getCode() + " host=" + host.getId() + ".");
        PartyController.close(party);
    }
}
