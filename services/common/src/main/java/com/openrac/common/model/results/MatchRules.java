package com.openrac.common.model.results;

import com.openrac.common.net.packets.model.rac3.GameMode;
import com.openrac.common.system.constants.ResultConstants;

import java.util.List;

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
            case null, default -> SideTally.of(roster, false).findLeader();
        };
    }

    /**
     * Tells whether a match can have ended as it says. func_L39_00670438 uses separate end conditions
     * for the three game modes.
     * @param match A complete match.
     * @return Whether its winner reached what the reason names.
     */

    static boolean isOutcomePlausible(Match match) {
        GameMode mode = GameMode.get(match.mode());

        return switch (match.reason()) {
            case ResultConstants.FRAG_LIMIT -> mode == GameMode.DEATHMATCH && match.limit() > 0 && match.winner() >= 0
                    && SideTally.of(match.roster(), false).getPoints(match.winner()) >= match.limit();
            case ResultConstants.BASE_DESTROYED -> mode == GameMode.SIEGE && match.winner() >= 0;
            case ResultConstants.CAPTURE_LIMIT -> mode == GameMode.CAPTURE_THE_FLAG && match.limit() > 0 && match.winner() >= 0
                    && match.winner() == findCaptureWinner(match);
            default -> match.winner() == decideWinner(match.mode(), match.reason(), match.blue(), match.red(), match.winner(), match.roster());
        };
    }

    /**
     * @param match A match of capture the flag.
     * @return The team that reached the capture limit, or NOBODY.
     */

    private static int findCaptureWinner(Match match) {
        // The game checks the blue team first.
        if (match.blue() >= match.limit()) return 0;

        // Nobody wins while both are short of it.
        return match.red() >= match.limit() ? 1 : ResultConstants.NOBODY;
    }
}
