package com.openrac.server.party;

import com.openrac.net.packets.DiscRegion;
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
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long PERIOD = 30_000;
    private static final long GRACE = 10_000;
    private final int generation = RANDOM.nextInt();
    private final Set<Session> voters = new LinkedHashSet<>();
    private final Set<Session> loading = new HashSet<>();
    private final Map<Session, byte[]> answers = new HashMap<>();
    private int round;
    private int sample = RANDOM.nextInt(5);
    private long deadline;
    private long next;
    private boolean active;
    private boolean initial;
    private boolean newcomer;

    /**
     * A tie ends the match without accusing anyone.
     */

    record Result(boolean tie, Set<Session> mismatched, Set<Session> missing) {
    }

    /**
     * Freeze membership. A join during a vote gets its own immediate follow-up.
     */

    void joined() {
        newcomer = true;
    }

    /**
     * Drop departed voters and their answers, even when the numeric slot returns.
     */

    void left(Session member) {
        voters.remove(member);
        answers.remove(member);
        loading.remove(member);
    }

    /**
     * LOADING zero and a digest both establish map readiness.
     */

    void ready(Session member, long now) {
        if (loading.remove(member) && loading.isEmpty()) deadline = Math.min(deadline, now + GRACE);
    }

    /**
     * The first accepted answer wins. Stale, duplicate and late replies have no effect.
     */

    boolean answer(Session member, int match, int number, byte[] pair, long now) {
        if (!active || match != generation || number != round || pair.length != 32 || !voters.contains(member)
                || now >= deadline || answers.putIfAbsent(member, pair) != null) return false;
        ready(member, now);
        return true;
    }

    /**
     * Called at START, on replies and by the one-second sweep. The first challenge can
     * travel while the maps load. Subsequent challenges use only the response grace.
     */

    Result poll(Party party, long now) {
        if (!active && (now >= next || newcomer)) start(party, now);
        if (!active) return null;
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
                for (Session member : answers.keySet())
                    if (!bad.contains(member) && member.getRegion() == region) group.add(member);
                if (!majority(group, 16, bad)) tie = true;
            }
        }

        Log.info("Integrity result party=" + party.getCode() + " match=" + generation + " round=" + round + " replies=" + answers.size()
                + " missing=" + missing.size() + " mismatches=" + bad.size() + " tie=" + tie);
        if (initial) next = now + PERIOD;
        return new Result(tie, bad, missing);
    }

    /**
     * Advance the sample by a full rotation before reusing an index.
     */

    private void start(Party party, long now) {
        initial = round == 0 || newcomer;
        newcomer = false;
        next = now + PERIOD;
        answers.clear();
        voters.clear();
        loading.clear();
        for (Session member : party.getMembers())
            if (member.checksData() && !member.isAway()) voters.add(member);
        if (voters.isEmpty()) return;

        active = true;
        deadline = now + GRACE;
        if (initial) {
            loading.addAll(voters);
            deadline += Constants.LOAD_IDLE_SECONDS * 1000L;
        }
        round++;
        sample = (sample + 1) % 5;
        byte[] nonce = new byte[32];
        RANDOM.nextBytes(nonce);
        OutgoingPacket packet = new OutgoingPacket(Packets.INTEGRITY.ordinal(), initial ? 0 : 1);
        packet.writeUnsignedByte(1);
        packet.writeUnsignedByte(sample);
        packet.writeInt(generation);
        packet.writeInt(round);
        packet.writeBytes(nonce);
        for (Session member : voters) member.send(packet);
        Log.info("Integrity challenge party=" + party.getCode() + " match=" + generation + " round=" + round + " sample=" + sample
                + " voters=" + voters.size() + " legacyOrAway=" + (party.getMembers().size() - voters.size()));
    }

    /**
     * Only surviving members get the first-round release.
     */

    void release() {
        if (!initial) return;
        OutgoingPacket ok = new OutgoingPacket(Packets.INTEGRITY.ordinal(), 3);
        ok.writeInt(generation);
        ok.writeInt(round);
        for (Session member : voters) member.send(ok);
    }

    /**
     * No comparison for a singleton. A plurality is insufficient even with several distinct values.
     */

    private boolean majority(Set<Session> group, int offset, Set<Session> bad) {
        if (group.size() < 2) return true;
        for (Session candidate : group) {
            byte[] digest = answers.get(candidate);
            Set<Session> other = new HashSet<>();
            for (Session member : group)
                if (!Arrays.equals(digest, offset, offset + 16, answers.get(member), offset, offset + 16)) other.add(member);
            if (2 * other.size() < group.size()) {
                bad.addAll(other);
                return true;
            }
        }
        return false;
    }
}
