package com.openrac.server.game.integrity;

import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.IntegrityConstants;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Compares the digests of one vote. What every disc shares is compared first, among everybody, and
 * then each disc's own part, among those who play it: a member already outvoted has no say in it.
 */

final class DigestVote {
    private final Map<Session, byte[]> answers;
    private final Set<Session> mismatched = new LinkedHashSet<>();
    private final boolean tied;

    /**
     * Counts the vote.
     * @param answers Each member's digests, the shared one first.
     */

    DigestVote(Map<Session, byte[]> answers) {
        this.answers = answers;
        // Shared outliers cannot break a regional tie.
        this.tied = !hasMajority(answers.keySet(), 0) || !hasRegionalMajorities();
    }

    /**
     * @param first A member.
     * @param second Another member.
     * @param offset The first byte of the digest to compare.
     * @return Whether both sent the same one.
     */

    private boolean agree(Session first, Session second, int offset) {
        int end = offset + IntegrityConstants.DIGEST_BYTES;

        return Arrays.equals(answers.get(first), offset, end, answers.get(second), offset, end);
    }

    /**
     * Compares each disc's own digest among those who play that disc.
     * @return Whether every disc has a majority.
     */

    private boolean hasRegionalMajorities() {
        boolean decided = true;

        for (DiscRegion region : DiscRegion.values()) {
            Set<Session> group = new LinkedHashSet<>();

            // Outliers already found do not count toward a region's tie.
            for (Session member : answers.keySet()) if (!mismatched.contains(member) && member.getClient().getRegion() == region) group.add(member);

            // A region with no majority cannot name an outlier.
            if (!hasMajority(group, IntegrityConstants.DIGEST_BYTES)) decided = false;
        }

        return decided;
    }

    /**
     * Finds the members whose digest differs from a strict majority's. A plurality is not enough.
     * @param group The answering members to compare.
     * @param offset The first byte of the digest to compare.
     * @return Whether a strict majority exists.
     */

    private boolean hasMajority(Set<Session> group, int offset) {
        // One answer has nothing to disagree with.
        if (group.size() < 2) return true;

        for (Session candidate : group) {
            Set<Session> others = new HashSet<>();

            // Members whose digest differs from the candidate's are the minority.
            for (Session member : group) if (!agree(candidate, member, offset)) others.add(member);

            // A strict majority must agree with the candidate.
            if (2 * others.size() < group.size()) {
                mismatched.addAll(others);
                return true;
            }
        }

        return false;
    }

    /**
     * @return Whether some group had no majority, which accuses nobody.
     */

    boolean isTied() {
        return tied;
    }

    /**
     * @return The members a majority outvoted.
     */

    Set<Session> getMismatched() {
        return mismatched;
    }
}
