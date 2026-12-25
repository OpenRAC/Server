package com.openrac.common.model.results;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.system.constants.ResultConstants;

import java.util.List;
import java.util.UUID;

/**
 * Names the winners of Deadlocked's matches and refuses ends its rules cannot reach.
 */

@DisplayName("Deadlocked Rules")
class DeadlockedRulesTests {
    private static final int CONQUEST = 0;
    private static final int CAPTURE_THE_FLAG = 1;
    private static final int DEATHMATCH = 2;
    private static final int KING_OF_THE_HILL = 3;
    private static final int JUGGERNAUT = 4;
    private static final List<Integer> NONE = List.of(0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

    /**
     * @param slot The player's slot and client.
     * @param team Its team, or -1.
     * @param state How it left.
     * @param score Its score.
     * @return Its row of the result, after ten minutes.
     */

    private static RosterEntry row(int slot, int team, Participation state, Score score) {
        return new RosterEntry(new Seat(slot, slot, 0, team, 0, SignedResult.GUEST), 600_000, state, score);
    }

    /**
     * @param kills A player's kills.
     * @param points Its points of the mode.
     * @return Its score.
     */

    private static Score score(int kills, int points) {
        return new Score(kills, 0, 0, 0, 0, points);
    }

    /**
     * @param mode The game mode.
     * @param rules The rule bits.
     * @param individual Whether everybody plays alone.
     * @param limit The score that ends it.
     * @param reason Why it ended.
     * @param teams The teams' scores.
     * @param winner The winner it names.
     * @param roster The players.
     * @return Whether such a match can have happened.
     */

    private static boolean isPlausible(int mode, int rules, boolean individual, int limit, int reason, List<Integer> teams, int winner, RosterEntry... roster) {
        return DeadlockedRules.isOutcomePlausible(new Match(OnlineGame.DEADLOCKED, UUID.randomUUID(), "key", 41, mode, rules, individual, limit, 0, 600_000,
                List.of(new HostElection(0, 0)), reason, teams, winner, List.of(roster)));
    }

    @Test
    @DisplayName("When the time is up the score decides")
    void testTimeLimit() {
        List<RosterEntry> alone = List.of(row(0, -1, Participation.PRESENT, score(3, 0)), row(1, -1, Participation.PRESENT, score(5, 0)),
                row(2, -1, Participation.LEFT, score(9, 0)));
        List<RosterEntry> teams = List.of(row(0, 0, Participation.PRESENT, score(3, 20)), row(1, 1, Participation.PRESENT, score(5, 10)),
                row(2, 0, Participation.LEFT, score(9, 5)));

        // Alone, whoever left is out of it. A team keeps its points.
        Assertions.assertEquals(1, DeadlockedRules.decideWinner(DEATHMATCH, ResultConstants.TIME_LIMIT, 0, true, NONE, -1, alone));
        Assertions.assertEquals(0, DeadlockedRules.decideWinner(DEATHMATCH, ResultConstants.TIME_OVER, 1, false, NONE, -1, teams));
        Assertions.assertEquals(0, DeadlockedRules.decideWinner(KING_OF_THE_HILL, ResultConstants.TIME_LIMIT, 1, false, NONE, -1, teams));

        List<Integer> flags = List.of(1, 3, 0, 0, 0, 0, 0, 0, 0, 0);

        Assertions.assertEquals(1, DeadlockedRules.decideWinner(CAPTURE_THE_FLAG, ResultConstants.TIME_LIMIT, 1, false, flags, -1, teams));
        Assertions.assertEquals(-1, DeadlockedRules.decideWinner(CONQUEST, ResultConstants.TIME_LIMIT, 1, false, NONE, 0, teams));
    }

    @Test
    @DisplayName("Rules whose winner the final does not show end in no winner")
    void testUnknownWinners() {
        List<RosterEntry> roster = List.of(row(0, -1, Participation.PRESENT, score(3, 0)), row(1, -1, Participation.PRESENT, score(5, 0)));

        Assertions.assertEquals(-1, DeadlockedRules.decideWinner(DEATHMATCH, ResultConstants.TIME_LIMIT, ResultConstants.RULE_SURVIVOR, true, NONE, 1, roster));
        Assertions.assertEquals(-1, DeadlockedRules.decideWinner(CONQUEST, ResultConstants.TIME_LIMIT, ResultConstants.RULE_NODES, false, NONE, 1, roster));
        Assertions.assertEquals(1, DeadlockedRules.decideWinner(DEATHMATCH, ResultConstants.LAST_ALIVE, ResultConstants.RULE_SURVIVOR, true, NONE, 1, roster));
        Assertions.assertEquals(-1, DeadlockedRules.decideWinner(DEATHMATCH, ResultConstants.UNFINISHED, 0, true, NONE, 1, roster));
    }

    @Test
    @DisplayName("Every end needs its mode, its rule and its score")
    void testOutcomes() {
        RosterEntry first = row(0, 0, Participation.PRESENT, score(5, 119));
        RosterEntry second = row(1, 1, Participation.PRESENT, score(1, 3));
        List<Integer> points = List.of(200, 40, 0, 0, 0, 0, 0, 0, 0, 0);

        Assertions.assertTrue(isPlausible(DEATHMATCH, 1, false, 5, ResultConstants.FRAG_LIMIT, NONE, 0, first, second));
        Assertions.assertFalse(isPlausible(DEATHMATCH, 1, false, 6, ResultConstants.FRAG_LIMIT, NONE, 0, first, second));
        Assertions.assertFalse(isPlausible(CONQUEST, 1, false, 5, ResultConstants.FRAG_LIMIT, NONE, 0, first, second));
        Assertions.assertTrue(isPlausible(JUGGERNAUT, 0, true, 5, ResultConstants.FRAG_LIMIT, NONE, 0, first, second));

        // Points count in tens, the hill in half minutes.
        Assertions.assertTrue(isPlausible(CONQUEST, 1, false, 20, ResultConstants.POINT_LIMIT, points, 0, first, second));
        Assertions.assertFalse(isPlausible(CONQUEST, 1, false, 21, ResultConstants.POINT_LIMIT, points, 0, first, second));
        Assertions.assertTrue(isPlausible(KING_OF_THE_HILL, 1, false, 4, ResultConstants.HILL_LIMIT, NONE, 0, first, second));
        Assertions.assertFalse(isPlausible(KING_OF_THE_HILL, 1, false, 5, ResultConstants.HILL_LIMIT, NONE, 0, first, second));

        Assertions.assertFalse(isPlausible(CAPTURE_THE_FLAG, 1, false, 201, ResultConstants.FLAG_LIMIT, points, 0, first, second));
        Assertions.assertFalse(isPlausible(CONQUEST, 1, false, 0, ResultConstants.NODE_LIMIT, points, 0, first, second));
        Assertions.assertTrue(isPlausible(CONQUEST, 5, false, 0, ResultConstants.NODE_LIMIT, points, 0, first, second));
        Assertions.assertTrue(isPlausible(DEATHMATCH, 1, false, 0, ResultConstants.LAST_PRESENT, NONE, 1, first, second));
        Assertions.assertFalse(isPlausible(DEATHMATCH, 1, false, 0, ResultConstants.LAST_PRESENT, NONE, -1, first, second));
    }
}
