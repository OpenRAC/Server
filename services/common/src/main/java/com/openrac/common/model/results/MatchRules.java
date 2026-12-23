package com.openrac.common.model.results;

import com.openrac.common.net.packets.model.rac3.GameMode;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.system.constants.ResultConstants;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How Up Your Arsenal ends a match and names its winner, as its own code does.
 */

public final class MatchRules {
    private MatchRules() {}

    /**
     * Names the winner. func_L39_00670D90 uses the objective winner for reasons 2 through 4.
     * @param mode The game mode.
     * @param reason Why the match ended.
     * @param blue The blue team's score.
     * @param red The red team's score.
     * @param objective The side that completed the objective, or NOBODY.
     * @param roster Everybody who started the match.
     * @return The winning side, or NOBODY.
     */

    public static int decideWinner(int mode, int reason, int blue, int red, int objective, List<RosterEntry> roster) {
        // A partial match has no winner.
        if (reason == ResultConstants.UNFINISHED) return ResultConstants.NOBODY;

        // Whoever completed the objective won.
        if (reason != ResultConstants.TIME_LIMIT && reason != ResultConstants.LAST_REASON) return objective;

        return switch (GameMode.get(mode)) {
            // Nobody destroyed the other base in time.
            case SIEGE -> ResultConstants.NOBODY;
            case CAPTURE_THE_FLAG -> blue == red ? ResultConstants.NOBODY : blue > red ? 0 : 1;
            case null, default -> findLeader(roster);
        };
    }

    /**
     * @param roster Everybody who started a deathmatch.
     * @return The side with the most points, then the fewest deaths, or NOBODY for a tie.
     */

    private static int findLeader(List<RosterEntry> roster) {
        Map<Integer, Integer> points = new HashMap<>();
        Map<Integer, Integer> deaths = new HashMap<>();
        int leader = ResultConstants.NOBODY;
        boolean tied = false;

        for (RosterEntry player : roster) {
            // Only players who stayed count for their side.
            if (player.state() != Participation.PRESENT) continue;

            points.merge(player.seat().getSide(), player.score().getPoints(), Integer::sum);
            deaths.merge(player.seat().getSide(), player.score().deaths(), Integer::sum);
        }

        for (int side : points.keySet()) {
            int order = leader == ResultConstants.NOBODY ? 1 : Integer.compare(points.get(side), points.get(leader));

            // Fewer deaths decide between equal points.
            if (order == 0) order = Integer.compare(deaths.get(leader), deaths.get(side));

            // A tie lasts until somebody beats both.
            if (order > 0) leader = side;
            if (order >= 0) tied = order == 0;
        }

        return tied ? ResultConstants.NOBODY : leader;
    }
}
