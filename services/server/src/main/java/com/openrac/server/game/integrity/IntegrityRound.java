package com.openrac.server.game.integrity;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.TelemetryController;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Presence;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.IntegrityConstants;
import com.openrac.server.system.constants.SessionConstants;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * A match's series of votes on game data. Each console has one vote, whoever sits at it; the
 * server picks every challenge and never asks the host to decide. Everything here is touched
 * under the party's own lock.
 */

public final class IntegrityRound {
    private static final SecureRandom random = new SecureRandom();

    private final boolean required;
    private final int generation = random.nextInt();

    private final Set<Session> voters = new LinkedHashSet<>();
    private final Set<Session> loading = new HashSet<>(); // Voters whose map is not up yet.
    private final Map<Session, byte[]> answers = new HashMap<>();
    private final Map<Session, Activity> activity = new HashMap<>(); // What each voter was doing when challenged.
    private final Map<Session, Integer> misses = new HashMap<>(); // Challenges left open in a row.

    private int round;
    private int sample = random.nextInt(IntegrityConstants.SAMPLES);
    private long deadline;
    private long next;
    private boolean active;
    private boolean initial;
    private boolean newcomer;

    /**
     * Starts the votes of a match under the server's own rule.
     */

    public IntegrityRound() {
        this(IntegrityConstants.REQUIRE_INTEGRITY);
    }

    /**
     * Starts the votes of a match.
     * @param required Whether a client that keeps leaving challenges open is removed.
     */

    public IntegrityRound(boolean required) {
        this.required = required;
    }

    /**
     * Notes a join so the next poll starts a fresh vote. A join during a vote gets its own
     * immediate follow-up.
     */

    public void join() {
        newcomer = true;
    }

    /**
     * Drops a departed voter and its answers, even when its slot returns.
     * @param member The session that left.
     */

    public void leave(Session member) {
        activity.remove(member);
        misses.remove(member);
        voters.remove(member);
        answers.remove(member);
        loading.remove(member);
    }

    /**
     * Marks a member's map as loaded, which both LOADING zero and an answer show.
     * @param member The session that reported readiness.
     * @param now The current time in milliseconds.
     */

    public void ready(Session member, long now) {
        // The grace window only starts once the last map is loaded.
        if (loading.remove(member) && loading.isEmpty()) deadline = Math.min(deadline, now + IntegrityConstants.GRACE_MILLIS);
    }

    /**
     * Records a member's digests. The first accepted answer wins, and stale, duplicate and late
     * replies have no effect.
     * @param member The answering session.
     * @param match The match generation the reply claims.
     * @param number The round number the reply claims.
     * @param digests The shared and the disc's own digest.
     * @param now The current time in milliseconds.
     * @return Whether the answer was accepted.
     */

    public boolean answer(Session member, int match, int number, byte[] digests, long now) {
        // Only a well-formed reply of a voter to this very challenge counts.
        if (match != generation || number != round || digests.length != IntegrityConstants.ANSWER_BYTES || !voters.contains(member)) return false;

        // A delayed reply breaks the streak without changing a closed vote.
        activity.remove(member);
        misses.remove(member);

        // Only a live vote takes it, and only once.
        if (!active || now >= deadline || answers.putIfAbsent(member, digests) != null) return false;

        ready(member, now);

        return true;
    }

    /**
     * Starts a vote when one is due and closes it once it is complete or timed out. The first
     * challenge can travel while the maps load, and later ones only get the response grace.
     * @param party The party being checked.
     * @param now The current time in milliseconds.
     * @return The finished vote's result, or null while it is still open.
     */

    public Result poll(Party party, long now) {
        // A vote starts when it is due or a newcomer needs one.
        if (!active && (now >= next || newcomer)) start(party, now);

        // Without a vote there is nothing to close.
        if (!active) return null;

        // The vote closes early once everyone has answered.
        if (now < deadline && answers.size() != voters.size()) return null;

        active = false;

        DigestVote vote = new DigestVote(answers);
        Set<Session> missing = new LinkedHashSet<>(voters);
        Set<Session> skipped = new LinkedHashSet<>();

        missing.removeAll(answers.keySet());

        for (Session voter : voters) {
            boolean absent = missing.contains(voter);

            // Several challenges in a row left open are no accident.
            if (countMiss(voter, absent, now) >= IntegrityConstants.MAX_MISSES) skipped.add(voter);

            // Missing votes and split votes must remain distinguishable from mismatches.
            String outcome = absent ? "MISSING" : vote.getMismatched().contains(voter) ? "MISMATCH" : vote.isTied() ? "TIE" : "PASS";

            voter.getMetrics().setIntegrity(outcome);
            TelemetryController.logEvent(EventKind.INTEGRITY, voter, party, outcome, round);
        }

        Log.info("Integrity result party=" + party.getCode() + " match=" + generation + " round=" + round + " replies=" + answers.size()
                + " missing=" + missing.size() + " mismatches=" + vote.getMismatched().size() + " tie=" + vote.isTied() + ".");

        // Operators need to see who disagreed, and on which digest.
        if (vote.isTied() || !vote.getMismatched().isEmpty()) answers.forEach(this::logDigests);

        // A long first round must not eat into the period.
        if (initial) next = now + IntegrityConstants.PERIOD_MILLIS;

        return new Result(vote.isTied(), vote.getMismatched(), missing, skipped);
    }

    /**
     * Logs the start of both digests of a voter. Equal data gives equal digests within a round.
     * @param member The voter.
     * @param digests The shared and the disc's own digest.
     */

    private void logDigests(Session member, byte[] digests) {
        HexFormat hex = HexFormat.of();
        int own = IntegrityConstants.DIGEST_BYTES;

        Log.info("Integrity digests session=" + member.getId() + " disc=" + member.getClient().getRegion() + " match=" + generation
                + " round=" + round + " sample=" + sample + " shared=" + hex.formatHex(digests, 0, 4)
                + " own=" + hex.formatHex(digests, own, own + 4) + ".");
    }

    /**
     * Counts a challenge left open by a client that was clearly playing: it kept sending and loaded
     * nothing since. Anything else starts the count over.
     * @param voter The voter.
     * @param absent Whether it did not answer.
     * @param now The current time in milliseconds.
     * @return How many it has left open in a row.
     */

    private int countMiss(Session voter, boolean absent, long now) {
        Activity before = activity.get(voter);
        Presence presence = voter.getPresence();
        boolean playing = before != null && before.traffic != presence.getActivity() && before.loads == presence.getLoads()
                && !voter.isAway() && !presence.isLoading(now) && voter.getChannel().isActive();

        // A client that answered, idled or loaded has an excuse.
        if (!absent || !playing) {
            misses.remove(voter);
            return 0;
        }

        return misses.merge(voter, 1, Integer::sum);
    }

    /**
     * Sends a new challenge to every checking member. The sample goes through every place before one
     * repeats.
     * @param party The party being challenged.
     * @param now The current time in milliseconds.
     */

    private void start(Party party, long now) {
        initial = round == 0 || newcomer;
        newcomer = false;
        next = now + IntegrityConstants.PERIOD_MILLIS;
        answers.clear();
        voters.clear();
        loading.clear();

        // Old clients and away players cannot answer a challenge.
        for (Session member : party.getMembers()) if (member.getClient().hasDataChecks() && !member.isAway()) voters.add(member);

        // Nobody can vote, so the round never opens.
        if (voters.isEmpty()) return;

        active = true;
        deadline = now + IntegrityConstants.GRACE_MILLIS;

        // The first challenge waits for maps still loading.
        if (initial) {
            loading.addAll(voters);
            deadline += SessionConstants.LOAD_IDLE_SECONDS * 1000L;
        }

        round++;
        sample = (sample + 1) % IntegrityConstants.SAMPLES;
        activity.clear();
        misses.keySet().retainAll(voters);

        OutgoingPacket packet = createChallenge();

        for (Session member : voters) {
            Presence presence = member.getPresence();

            // Misses count only where the server requires a check the client has.
            if (required && member.getClient().getProtocol() == SessionConstants.CURRENT_PROTOCOL && !presence.isLoading(now))
                activity.put(member, new Activity(presence.getActivity(), presence.getLoads()));

            member.send(packet);
        }

        Log.info("Integrity challenge party=" + party.getCode() + " match=" + generation + " round=" + round + " sample=" + sample
                + " voters=" + voters.size() + " legacyOrAway=" + (party.getMembers().size() - voters.size()) + ".");
    }

    /**
     * @return The current round's challenge, with a nonce no earlier answer fits.
     */

    private OutgoingPacket createChallenge() {
        // The first challenge and later ones use different opcodes.
        Opcodes.Integrity opcode = initial ? Opcodes.Integrity.FIRST_CHALLENGE : Opcodes.Integrity.CHALLENGE;
        OutgoingPacket packet = new OutgoingPacket(Packets.INTEGRITY.ordinal(), opcode.ordinal());
        byte[] nonce = new byte[IntegrityConstants.NONCE_BYTES];

        random.nextBytes(nonce);

        packet.writeUnsignedByte(NetworkConstants.CHALLENGE_VERSION);
        packet.writeUnsignedByte(sample);
        packet.writeInt(generation);
        packet.writeInt(round);
        packet.writeBytes(nonce);

        return packet;
    }

    /**
     * Lets the surviving members play once the first round passed.
     */

    public void release() {
        // Only the first round ends with a release.
        if (!initial) return;

        OutgoingPacket packet = new OutgoingPacket(Packets.INTEGRITY.ordinal(), Opcodes.Integrity.RELEASE.ordinal());

        packet.writeInt(generation);
        packet.writeInt(round);

        for (Session member : voters) member.send(packet);
    }

    /**
     * What a voter was doing when its challenge went out.
     * @param traffic The packets it had sent.
     * @param loads The maps it had loaded.
     */

    private record Activity(long traffic, long loads) {
    }

    /**
     * What a finished vote found. A tie ends the match without accusing anyone.
     * @param tie Whether some group had no majority.
     * @param mismatched The members a majority outvoted.
     * @param missing The voters that did not answer in time.
     * @param skipped The voters that left several challenges open while playing.
     */

    public record Result(boolean tie, Set<Session> mismatched, Set<Session> missing, Set<Session> skipped) {

        /**
         * @return The same result with nobody outvoted and no tie. Skipped checks stay.
         */

        public Result withoutVerdict() {
            return new Result(false, Set.of(), missing, skipped);
        }
    }
}
