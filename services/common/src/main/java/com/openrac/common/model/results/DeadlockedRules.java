package com.openrac.common.model.results;

import com.openrac.common.net.packets.model.rac4.GameMode;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.system.constants.ResultConstants;

import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;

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
     * @param teams The score of each team, whoever left included.
     * @param objective The side that completed the objective, or NOBODY.
     * @param roster Everybody who started the match.
     * @return The winning side, or NOBODY.
     */

    public static int decideWinner(int mode, int reason, int rules, boolean individual, List<Integer> teams, int objective, List<RosterEntry> roster) {
        // A partial match has no winner.
        if (reason == ResultConstants.UNFINISHED) return ResultConstants.NOBODY;

        // Whoever completed the objective won.
        if (!isTimeUp(reason)) return objective;

        // The final says neither who lives nor who holds which nodes.
        if (!isShown(rules)) return ResultConstants.NOBODY;

        // Teams keep the points of whoever left. Players alone do not.
        SideTally tally = SideTally.of(roster, !individual);

        return switch (GameMode.get(mode)) {
            case CONQUEST, CAPTURE_THE_FLAG -> findBestTeam(teams);
            case KING_OF_THE_HILL -> individual ? tally.findObjectiveLeader() : findBestTeam(teams);
            // Between equal teams the deaths decide.
            case null, default -> individual ? tally.findLeader() : tally.findLeader(teams);
        };
    }

    /**
     * Tells whether the game's broadcast can name this winner. It goes out before the game decides by
     * the score, so it usually names nobody then.
     * @param match A complete match.
     * @param objective The side the broadcast names.
     * @return Whether the two agree.
     */

    public static boolean isNamedBy(Match match, int objective) {
        return objective == ResultConstants.NOBODY || objective == match.winner() || isTimeUp(match.reason()) && !isShown(match.rules());
    }

    /**
     * Tells whether a match can have ended as it says.
     * @param match A complete match.
     * @return Whether its teams' scores are those of their players, and its winner reached what the
     * reason names.
     */

    static boolean isOutcomePlausible(Match match) {
        // The winner comes from these.
        if (!IntStream.range(0, match.teams().size()).allMatch(team -> isTeamPlausible(match, team))) return false;

        // Only the time can run out without a winner.
        if (isTimeUp(match.reason()))
            return match.winner() == decideWinner(match.mode(), match.reason(), match.rules(), match.individual(), match.teams(), match.winner(), match.roster());

        GameMode mode = GameMode.get(match.mode());
        boolean nodes = (match.rules() & ResultConstants.RULE_NODES) != 0;
        boolean survivor = (match.rules() & ResultConstants.RULE_SURVIVOR) != 0;

        return match.winner() >= 0 && switch (match.reason()) {
            // The Juggernaut wins by kills too.
            case ResultConstants.FRAG_LIMIT -> (mode == GameMode.DEATHMATCH || mode == GameMode.JUGGERNAUT) && hasReached(match);
            case ResultConstants.POINT_LIMIT -> mode == GameMode.CONQUEST && !nodes && hasReached(match);
            case ResultConstants.FLAG_LIMIT -> mode == GameMode.CAPTURE_THE_FLAG && hasReached(match);
            // How many nodes it held is not in the final.
            case ResultConstants.NODE_LIMIT -> mode == GameMode.CONQUEST && nodes;
            case ResultConstants.HILL_LIMIT -> mode == GameMode.KING_OF_THE_HILL && hasReached(match);
            // Nor is who was still alive.
            case ResultConstants.LAST_ALIVE -> survivor;
            case ResultConstants.LAST_PRESENT -> isAlone(match);
            default -> false;
        };
    }

    /**
     * @param match A match.
     * @param score A player's score.
     * @return Whether its seconds on the hill or as the Juggernaut fit into the match.
     */

    static boolean isTimePlausible(Match match, Score score) {
        GameMode mode = GameMode.get(match.mode());

        // Elsewhere it counts points, or nothing.
        if (mode != GameMode.KING_OF_THE_HILL && mode != GameMode.JUGGERNAUT) return true;

        return score.third() <= match.getDuration() / 1000 + ResultConstants.OBJECTIVE_SLACK;
    }

    /**
     * @param mode The game mode.
     * @return Whether it never has teams.
     */

    static boolean isAlwaysAlone(int mode) {
        return GameMode.get(mode) == GameMode.JUGGERNAUT;
    }

    /**
     * Compares a team's score with its players'. Whoever left counts on for the team, but his row
     * is from the last checkpoint.
     * @param match A complete match.
     * @param team The team.
     * @return Whether the score can be theirs.
     */

    private static boolean isTeamPlausible(Match match, int team) {
        int score = match.teams().get(team);
        List<RosterEntry> members = match.roster().stream().filter(player -> player.seat().team() == team).toList();

        // Alone nobody has a team, and an empty one scores nothing.
        if (match.individual() || members.isEmpty()) return score == 0;

        GameMode mode = GameMode.get(match.mode());

        // A node's points are the team's own.
        if (mode == GameMode.CONQUEST) return true;

        int known = Math.max(0, members.stream().mapToInt(player -> getPoints(player.score(), mode)).sum());
        int unseen = ResultConstants.LEAVER_POINTS * (int) members.stream().filter(player -> player.state() != Participation.PRESENT).count();
        // Only kills can be lost again, by suicides.
        int least = mode == GameMode.DEATHMATCH ? known - unseen : known;

        return score >= least && score <= known + unseen;
    }

    /**
     * @param score A player's score.
     * @param mode A mode of teams, but for Conquest.
     * @return What it adds to the team's.
     */

    private static int getPoints(Score score, GameMode mode) {
        return switch (mode) {
            case CAPTURE_THE_FLAG -> score.first();
            case KING_OF_THE_HILL -> score.third();
            default -> score.getPoints();
        };
    }

    /**
     * @param match A match that ended because everybody else left.
     * @return Whether at most one side is still there.
     */

    private static boolean isAlone(Match match) {
        return match.roster().stream().filter(player -> player.state() == Participation.PRESENT).map(player -> player.seat().getSide()).distinct().count() <= 1;
    }

    /**
     * @param match A match that ended at its limit.
     * @return Whether the winner's score is that high.
     */

    private static boolean hasReached(Match match) {
        // Without a limit nothing ends there.
        if (match.limit() <= 0) return false;

        return switch (GameMode.get(match.mode())) {
            case CONQUEST -> getScore(match) >= match.limit() * ResultConstants.CONQUEST_STEP;
            // Each player's seconds are cut to whole ones.
            case KING_OF_THE_HILL -> getScore(match) + countWinners(match) > match.limit() * ResultConstants.HILL_STEP;
            case null, default -> getScore(match) >= match.limit();
        };
    }

    /**
     * @param match A match with a winner.
     * @return The players of the winning side who scored.
     */

    private static long countWinners(Match match) {
        return match.roster().stream().filter(player -> player.seat().getSide() == match.winner() && player.score().third() > 0).count();
    }

    /**
     * @param match A match with a winner.
     * @return The winning side's score.
     */

    private static int getScore(Match match) {
        // Alone the player's own row has it.
        if (match.individual()) {
            SideTally tally = SideTally.of(match.roster(), false);

            return GameMode.get(match.mode()) == GameMode.KING_OF_THE_HILL ? tally.getObjective(match.winner()) : tally.getPoints(match.winner());
        }

        // A winner past the teams is refused, not read.
        return match.winner() < match.teams().size() ? match.teams().get(match.winner()) : 0;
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
     * @param reason Why a match ended.
     * @return Whether its time was up, so that the score decides.
     */

    private static boolean isTimeUp(int reason) {
        return reason == ResultConstants.TIME_LIMIT || reason == ResultConstants.TIME_OVER;
    }

    /**
     * @param rules The rule bits the host chose.
     * @return Whether a result shows what decides when the time is up.
     */

    private static boolean isShown(int rules) {
        return (rules & (ResultConstants.RULE_NODES | ResultConstants.RULE_SURVIVOR)) == 0;
    }
}
