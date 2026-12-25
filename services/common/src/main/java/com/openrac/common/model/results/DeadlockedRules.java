package com.openrac.common.model.results;

import com.openrac.common.net.packets.model.rac4.GameMode;
import com.openrac.common.system.constants.ResultConstants;

import java.util.Collections;
import java.util.List;

/**
 * How Deadlocked ends a match and names its winner, as its own code does.
 */

public final class DeadlockedRules {
    private DeadlockedRules() {}

    /**
     * Names the winner. func_00544548 decides by the score when the time is up, every other reason
     * comes with the side that reached it.
     * @param mode The game mode.
     * @param reason Why the match ended.
     * @param rules The rule bits the host chose.
     * @param individual Whether everybody plays alone.
     * @param teams The score of each team.
     * @param objective The side that completed the objective, or NOBODY.
     * @param roster Everybody who started the match.
     * @return The winning side, or NOBODY.
     */

    public static int decideWinner(int mode, int reason, int rules, boolean individual, List<Integer> teams, int objective, List<RosterEntry> roster) {
        // A partial match has no winner.
        if (reason == ResultConstants.UNFINISHED) return ResultConstants.NOBODY;

        // Whoever completed the objective won.
        if (reason != ResultConstants.TIME_LIMIT && reason != ResultConstants.TIME_OVER) return objective;

        // Teams keep the points of whoever left. Players alone do not.
        SideTally tally = SideTally.of(roster, !individual);

        return switch (GameMode.get(mode)) {
            // The final does not say who holds how many nodes.
            case CONQUEST -> (rules & ResultConstants.RULE_NODES) != 0 ? ResultConstants.NOBODY : findBestTeam(teams);
            case CAPTURE_THE_FLAG -> findBestTeam(teams);
            case KING_OF_THE_HILL -> tally.findObjectiveLeader();
            // Nor who is still alive.
            case null, default -> (rules & ResultConstants.RULE_SURVIVOR) != 0 ? ResultConstants.NOBODY : tally.findLeader();
        };
    }

    /**
     * @param teams The score of each team.
     * @return The team with the most, or NOBODY for a tie.
     */

    private static int findBestTeam(List<Integer> teams) {
        int most = Collections.max(teams);

        // Two teams can have the most.
        return Collections.frequency(teams, most) == 1 ? teams.indexOf(most) : ResultConstants.NOBODY;
    }

    /**
     * Tells whether a match can have ended as it says.
     * @param match A complete match.
     * @return Whether its winner reached what the reason names.
     */

    static boolean isOutcomePlausible(Match match) {
        // Only the time can run out without a winner.
        if (match.reason() == ResultConstants.TIME_LIMIT || match.reason() == ResultConstants.TIME_OVER)
            return match.winner() == decideWinner(match.mode(), match.reason(), match.rules(), match.individual(), match.teams(), match.winner(), match.roster());

        GameMode mode = GameMode.get(match.mode());
        boolean nodes = (match.rules() & ResultConstants.RULE_NODES) != 0;
        boolean survivor = (match.rules() & ResultConstants.RULE_SURVIVOR) != 0;

        return match.winner() >= 0 && switch (match.reason()) {
            case ResultConstants.FRAG_LIMIT -> (mode == GameMode.DEATHMATCH || mode == GameMode.JUGGERNAUT) && hasReached(match);
            case ResultConstants.POINT_LIMIT -> mode == GameMode.CONQUEST && !nodes && hasReached(match);
            case ResultConstants.FLAG_LIMIT -> mode == GameMode.CAPTURE_THE_FLAG && hasReached(match);
            case ResultConstants.NODE_LIMIT -> mode == GameMode.CONQUEST && nodes;
            case ResultConstants.HILL_LIMIT -> mode == GameMode.KING_OF_THE_HILL && hasReached(match);
            case ResultConstants.LAST_ALIVE -> survivor;
            case ResultConstants.LAST_PRESENT -> true;
            default -> false;
        };
    }

    /**
     * @param match A match that ended at its limit.
     * @return Whether the winner's score is that high.
     */

    private static boolean hasReached(Match match) {
        SideTally tally = SideTally.of(match.roster(), !match.individual());

        // Without a limit nothing ends there.
        if (match.limit() <= 0) return false;

        return switch (GameMode.get(match.mode())) {
            case CONQUEST -> getScore(match) >= match.limit() * ResultConstants.CONQUEST_STEP;
            case CAPTURE_THE_FLAG -> getScore(match) >= match.limit();
            // Each player's seconds are cut to whole ones.
            case KING_OF_THE_HILL -> tally.getObjective(match.winner()) + match.roster().size() >= match.limit() * ResultConstants.HILL_STEP;
            case null, default -> tally.getPoints(match.winner()) >= match.limit();
        };
    }

    /**
     * @param match A match of teams.
     * @return The winning team's score.
     */

    private static int getScore(Match match) {
        // A winner past the teams is refused, not read.
        return match.winner() < match.teams().size() ? match.teams().get(match.winner()) : 0;
    }
}
