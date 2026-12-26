package com.openrac.common.model.results;

import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.system.constants.ResultConstants;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * What each side of a match scored together. A side is a team, or a slot when everybody plays alone.
 */

final class SideTally {
    private final Map<Integer, Integer> points = new HashMap<>();
    private final Map<Integer, Integer> deaths = new HashMap<>();
    private final Map<Integer, Integer> objectives = new HashMap<>();

    /**
     * Adds a roster up.
     * @param roster Everybody who started the match.
     * @param leavers Whether whoever left still counts for its side.
     * @return The sides' sums.
     */

    static SideTally of(List<RosterEntry> roster, boolean leavers) {
        SideTally tally = new SideTally();

        for (RosterEntry player : roster) {
            // Only some rules remember a player who leaves.
            if (!leavers && player.state() != Participation.PRESENT) continue;

            int side = player.seat().getSide();

            tally.points.merge(side, player.score().getPoints(), Integer::sum);
            tally.deaths.merge(side, player.score().deaths(), Integer::sum);
            tally.objectives.merge(side, player.score().third(), Integer::sum);
        }

        return tally;
    }

    /**
     * @return The side with the most points, then the fewest deaths, or NOBODY for a tie.
     */

    int findLeader() {
        int leader = ResultConstants.NOBODY;
        boolean tied = false;

        for (int side : points.keySet()) {
            // The first side leads until another one beats it.
            int order = leader == ResultConstants.NOBODY ? 1 : Integer.compare(points.get(side), points.get(leader));

            // Fewer deaths decide between equal points.
            if (order == 0) order = Integer.compare(deaths.get(leader), deaths.get(side));

            // A tie lasts until somebody beats both.
            if (order > 0) leader = side;
            // A side that lies behind changes nothing.
            if (order >= 0) tied = order == 0;
        }

        return tied ? ResultConstants.NOBODY : leader;
    }

    /**
     * Names the best team of a deathmatch. The game compares all its teams, so one without players
     * ties with one that scored nothing.
     * @param teams The score of each team.
     * @return The team with the most points, then the fewest deaths, or NOBODY for a tie.
     */

    int findLeader(List<Integer> teams) {
        int most = Collections.max(teams);

        // Nobody leads with nothing.
        if (most <= 0) return ResultConstants.NOBODY;

        List<Integer> best = IntStream.range(0, teams.size()).filter(team -> teams.get(team) == most).boxed().toList();
        int fewest = best.stream().mapToInt(team -> deaths.getOrDefault(team, 0)).min().orElse(0);
        List<Integer> leaders = best.stream().filter(team -> deaths.getOrDefault(team, 0) == fewest).toList();

        return leaders.size() == 1 ? leaders.getFirst() : ResultConstants.NOBODY;
    }

    /**
     * @return The side with the most points of the mode, or NOBODY for a tie.
     */

    int findObjectiveLeader() {
        int most = objectives.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        List<Integer> leaders = objectives.keySet().stream().filter(side -> objectives.get(side) == most).toList();

        // Nobody leads with nothing.
        return most > 0 && leaders.size() == 1 ? leaders.getFirst() : ResultConstants.NOBODY;
    }

    /**
     * @param side A side.
     * @return Its kills less its suicides.
     */

    int getPoints(int side) {
        return points.getOrDefault(side, 0);
    }

    /**
     * @param side A side.
     * @return Its points of the mode.
     */

    int getObjective(int side) {
        return objectives.getOrDefault(side, 0);
    }
}
