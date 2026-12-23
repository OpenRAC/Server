package com.openrac.server.party;

import com.openrac.net.packets.model.Admin;
import com.openrac.server.hub.Telemetry;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.utils.logger.Log;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * A match's bounded series of votes, under the party controller lock. Session identity gives one
 * vote per console. The server picks every challenge and never asks the host to arbitrate.
 */

final class IntegrityRound {
    private static final long PERIOD = 30_000; // Milliseconds between votes.
    private static final long GRACE = 10_000; // Milliseconds a vote waits for replies.
    private static final SecureRandom random = new SecureRandom();

    private final int generation = random.nextInt();
    private final Set<Session> voters = new LinkedHashSet<>();
    private final Set<Session> loading = new HashSet<>();
    private final Map<Session, byte[]> answers = new HashMap<>();
    private final boolean required;
    /** Both counters belong to the moment this challenge was sent. */
    private record Activity(long traffic, long loads) {}
    private final Map<Session, Activity> activity = new HashMap<>();
    private final Map<Session, Integer> misses = new HashMap<>();

    IntegrityRound() {
        this(Constants.REQUIRE_INTEGRITY);
    }

    IntegrityRound(boolean required) {
        this.required = required;
    }

    private int round;
    private int sample = random.nextInt(5);
    private long deadline;
    private long next;
    private boolean active;
    private boolean initial;
    private boolean newcomer;

    /**
     * Notes a join so the next poll starts a fresh vote. A join during a vote gets its own immediate follow-up.
     */

    void joined() {
        newcomer = true;
    }

    /**
     * Drops a departed voter and its answers, even when the numeric slot returns.
     * @param member The session that left.
     */

    void left(Session member) {
        activity.remove(member);
        misses.remove(member);
        voters.remove(member);
        answers.remove(member);
        loading.remove(member);
    }

    /**
     * Marks a member's map as loaded, since LOADING zero and a digest both establish readiness.
     * @param member The session that reported readiness.
     * @param now The current time in milliseconds.
     */

    void ready(Session member, long now) {
        // The grace window only starts once the last map is loaded.
        if (loading.remove(member) && loading.isEmpty()) deadline = Math.min(deadline, now + GRACE);
    }

    /**
     * Records a member's digest pair. The first accepted answer wins, and stale, duplicate and late replies have no effect.
     * @param member The answering session.
     * @param match The match generation the reply claims.
     * @param number The round number the reply claims.
     * @param pair The common and disc digests, 16 bytes each.
     * @param now The current time in milliseconds.
     * @return Whether the answer was accepted.
     */

    boolean answer(Session member, int match, int number, byte[] pair, long now) {
        // A delayed reply breaks the streak without changing a closed vote.
        if (match == generation && number == round && pair.length == 32 && voters.contains(member)) {
            activity.remove(member);
            misses.remove(member);
        }
        // Only a live round's first well-formed reply from a voter counts.
        if (!active || match != generation || number != round || pair.length != 32 || !voters.contains(member)
                || now >= deadline || answers.putIfAbsent(member, pair) != null) return false;
        ready(member, now);
        return true;
    }

    /**
     * Starts a vote when one is due and closes it once it is complete or timed out. The first challenge can
     * travel while the maps load, and later challenges use only the response grace.
     * @param party The party being checked.
     * @param now The current time in milliseconds.
     * @return The finished vote's result, or null while it is still open.
     */

    Result poll(Party party, long now) {
        // A vote starts when it is due or a newcomer needs one.
        if (!active && (now >= next || newcomer)) start(party, now);
        // No vote started, so there is nothing to close.
        if (!active) return null;

        // The vote closes early once everyone has answered.
        if (now < deadline && answers.size() != voters.size()) return null;

        active = false;
        Set<Session> missing = new LinkedHashSet<>(voters);
        missing.removeAll(answers.keySet());
        Set<Session> bad = new LinkedHashSet<>();
        boolean tie = !majority(answers.keySet(), 0, bad);

        // Shared outliers cannot break a regional tie.
        if (!tie) {
            for (DiscRegion region : DiscRegion.values()) {
                Set<Session> group = new LinkedHashSet<>();
                // Outliers already found do not count toward a region's tie.
                for (Session member : answers.keySet())
                    if (!bad.contains(member) && member.getRegion() == region) group.add(member);
                // A region with no majority cannot name an outlier.
                if (!majority(group, 16, bad)) tie = true;
            }
        }

        Set<Session> skipped = new LinkedHashSet<>();
        for (Session voter : voters) {
            Activity before = activity.get(voter);
            if (!missing.contains(voter) || before == null || before.traffic == voter.activity() || before.loads != voter.loads()
                    || voter.isAway() || voter.isLoading(now) || !voter.getChannel().isActive()) misses.remove(voter);
            else if (misses.merge(voter, 1, Integer::sum) >= 3) skipped.add(voter);

            // Missing votes and split votes must remain distinguishable from mismatches.
            String outcome = missing.contains(voter) ? "MISSING" : bad.contains(voter) ? "MISMATCH" : tie ? "TIE" : "PASS";
            voter.metrics.integrity = outcome;
            Telemetry.event(Admin.Kind.INTEGRITY, voter, party, outcome, round);
        }
        Log.info("Integrity result party=" + party.getCode() + " match=" + generation + " round=" + round + " replies=" + answers.size()
                + " missing=" + missing.size() + " mismatches=" + bad.size() + " tie=" + tie + ".");
        // A long first round must not eat into the period.
        if (initial) next = now + PERIOD;
        return new Result(tie, bad, missing, skipped);
    }

    /**
     * Sends a new challenge to every checking member. The sample advances by a full rotation before an index repeats.
     * @param party The party being challenged.
     * @param now The current time in milliseconds.
     */

    private void start(Party party, long now) {
        initial = round == 0 || newcomer;
        newcomer = false;
        next = now + PERIOD;
        answers.clear();
        voters.clear();
        loading.clear();
        for (Session member : party.getMembers())
            // Old clients and away players cannot answer a challenge.
            if (member.checksData() && !member.isAway()) voters.add(member);
        // Nobody can vote, so the round never opens.
        if (voters.isEmpty()) return;

        active = true;
        deadline = now + GRACE;
        // The first challenge waits for maps still loading.
        if (initial) {
            loading.addAll(voters);
            deadline += Constants.LOAD_IDLE_SECONDS * 1000L;
        }
        round++;
        sample = (sample + 1) % 5;
        byte[] nonce = new byte[32];
        random.nextBytes(nonce);
        // The first challenge and later ones use different opcodes.
        OutgoingPacket packet = new OutgoingPacket(Packets.INTEGRITY.ordinal(), initial ? Opcodes.Integrity.FIRST_CHALLENGE.ordinal() : Opcodes.Integrity.CHALLENGE.ordinal());
        packet.writeUnsignedByte(1);
        packet.writeUnsignedByte(sample);
        packet.writeInt(generation);
        packet.writeInt(round);
        packet.writeBytes(nonce);
        activity.clear();
        misses.keySet().retainAll(voters);
        for (Session member : voters) {
            if (required && member.getProtocol() == Constants.CURRENT_PROTOCOL && !member.isLoading(now))
                activity.put(member, new Activity(member.activity(), member.loads()));
            member.send(packet);
        }
        Log.info("Integrity challenge party=" + party.getCode() + " match=" + generation + " round=" + round + " sample=" + sample
                + " voters=" + voters.size() + " legacyOrAway=" + (party.getMembers().size() - voters.size()) + ".");
    }

    /**
     * Releases the surviving members once the first round passed.
     */

    void release() {
        // Only the first round ends with a release.
        if (!initial) return;

        OutgoingPacket ok = new OutgoingPacket(Packets.INTEGRITY.ordinal(), Opcodes.Integrity.RELEASE.ordinal());
        ok.writeInt(generation);
        ok.writeInt(round);
        for (Session member : voters) member.send(ok);
    }

    /**
     * Finds the members whose digest differs from a strict majority's. A singleton has nothing to compare, and a plurality is not enough.
     * @param group The answering members to compare.
     * @param offset The first byte of the digest slice to compare.
     * @param bad The set that collects the outvoted members.
     * @return Whether a strict majority exists.
     */

    private boolean majority(Set<Session> group, int offset, Set<Session> bad) {
        // One answer has nothing to disagree with.
        if (group.size() < 2) return true;


        for (Session candidate : group) {
            byte[] digest = answers.get(candidate);
            Set<Session> other = new HashSet<>();
            for (Session member : group)
                // Members whose slice differs from the candidate's are the minority.
                if (!Arrays.equals(digest, offset, offset + 16, answers.get(member), offset, offset + 16)) other.add(member);
            // A strict majority must agree with the candidate.
            if (2 * other.size() < group.size()) {
                bad.addAll(other);
                return true;
            }
        }
        return false;
    }

    /**
     * A tie ends the match without accusing anyone.
     */

    record Result(boolean tie, Set<Session> mismatched, Set<Session> missing, Set<Session> skipped) {
    }
}
