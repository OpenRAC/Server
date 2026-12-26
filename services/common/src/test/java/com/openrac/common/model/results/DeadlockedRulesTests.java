package com.openrac.common.model.results;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.system.constants.ResultConstants;

import java.util.Arrays;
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

    @Nested
    @DisplayName("Winner Tests")
    class WinnerTests {
        @Test
        @DisplayName("When the time is up the score decides")
        void testTimeLimit() {
            List<RosterEntry> alone = List.of(row(0, -1, Participation.PRESENT, score(3, 0)), row(1, -1, Participation.PRESENT, score(5, 0)),
                    row(2, -1, Participation.LEFT, score(9, 0)));
            List<RosterEntry> teams = List.of(row(0, 0, Participation.PRESENT, score(3, 20)), row(1, 1, Participation.PRESENT, score(5, 10)),
                    row(2, 0, Participation.LEFT, score(9, 5)));

            List<Integer> kills = List.of(12, 5, 0, 0, 0, 0, 0, 0, 0, 0);
            List<Integer> seconds = List.of(20, 10, 0, 0, 0, 0, 0, 0, 0, 0);
            List<Integer> flags = List.of(1, 3, 0, 0, 0, 0, 0, 0, 0, 0);

            // Alone, whoever left is out of it. A team keeps its points.
            Assertions.assertEquals(1, DeadlockedRules.decideWinner(DEATHMATCH, ResultConstants.TIME_LIMIT, 0, true, NONE, -1, alone));
            Assertions.assertEquals(0, DeadlockedRules.decideWinner(DEATHMATCH, ResultConstants.TIME_OVER, 1, false, kills, -1, teams));
            Assertions.assertEquals(0, DeadlockedRules.decideWinner(KING_OF_THE_HILL, ResultConstants.TIME_LIMIT, 1, false, seconds, -1, teams));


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
        @DisplayName("The broadcast may name nobody or the winner, and anybody where the final does not show it")
        void testNamed() {
            Match match = new Match(OnlineGame.DEADLOCKED, UUID.randomUUID(), "key", 41, DEATHMATCH, 0, true, 0, 0, 600_000, List.of(new HostElection(0, 0)),
                    ResultConstants.TIME_LIMIT, NONE, 1, List.of());
            Match survivor = new Match(OnlineGame.DEADLOCKED, UUID.randomUUID(), "key", 41, DEATHMATCH, ResultConstants.RULE_SURVIVOR, true, 0, 0, 600_000,
                    List.of(new HostElection(0, 0)), ResultConstants.TIME_LIMIT, NONE, -1, List.of());

            Assertions.assertTrue(DeadlockedRules.isNamedBy(match, -1));
            Assertions.assertTrue(DeadlockedRules.isNamedBy(match, 1));
            Assertions.assertFalse(DeadlockedRules.isNamedBy(match, 0));
            Assertions.assertTrue(DeadlockedRules.isNamedBy(survivor, 0));
        }
    }

    @Nested
    @DisplayName("Outcome Tests")
    class OutcomeTests {
        @Test
        @DisplayName("Every end needs its mode, its rule and its score")
        void testOutcomes() {
            RosterEntry first = row(0, 0, Participation.PRESENT, score(5, 119));
            RosterEntry second = row(1, 1, Participation.PRESENT, score(1, 3));
            RosterEntry gone = row(1, 1, Participation.LEFT, score(1, 3));
            List<Integer> kills = List.of(5, 1, 0, 0, 0, 0, 0, 0, 0, 0);
            List<Integer> points = List.of(200, 40, 0, 0, 0, 0, 0, 0, 0, 0);
            List<Integer> seconds = List.of(119, 3, 0, 0, 0, 0, 0, 0, 0, 0);

            Assertions.assertTrue(isPlausible(DEATHMATCH, 1, false, 5, ResultConstants.FRAG_LIMIT, kills, 0, first, second));
            Assertions.assertFalse(isPlausible(DEATHMATCH, 1, false, 6, ResultConstants.FRAG_LIMIT, kills, 0, first, second));
            Assertions.assertFalse(isPlausible(CONQUEST, 1, false, 5, ResultConstants.FRAG_LIMIT, kills, 0, first, second));
            Assertions.assertTrue(isPlausible(JUGGERNAUT, 0, true, 5, ResultConstants.FRAG_LIMIT, NONE, 0, row(0, -1, Participation.PRESENT, score(5, 0))));

            // Points count in tens, the hill in half minutes.
            Assertions.assertTrue(isPlausible(CONQUEST, 1, false, 20, ResultConstants.POINT_LIMIT, points, 0, first, second));
            Assertions.assertFalse(isPlausible(CONQUEST, 1, false, 21, ResultConstants.POINT_LIMIT, points, 0, first, second));
            Assertions.assertTrue(isPlausible(KING_OF_THE_HILL, 1, false, 3, ResultConstants.HILL_LIMIT, seconds, 0, first, second));
            Assertions.assertFalse(isPlausible(KING_OF_THE_HILL, 1, false, 5, ResultConstants.HILL_LIMIT, seconds, 0, first, second));

            Assertions.assertFalse(isPlausible(CONQUEST, 1, false, 0, ResultConstants.NODE_LIMIT, points, 0, first, second));
            Assertions.assertTrue(isPlausible(CONQUEST, 5, false, 0, ResultConstants.NODE_LIMIT, points, 0, first, second));

            // The last side there is alone.
            Assertions.assertTrue(isPlausible(DEATHMATCH, 1, false, 0, ResultConstants.LAST_PRESENT, kills, 0, first, gone));
            Assertions.assertFalse(isPlausible(DEATHMATCH, 1, false, 0, ResultConstants.LAST_PRESENT, kills, 0, first, second));
            Assertions.assertFalse(isPlausible(DEATHMATCH, 1, false, 0, ResultConstants.LAST_PRESENT, kills, -1, first, gone));
        }

        @Test
        @DisplayName("Only the winner's own seconds are padded for the hill's limit")
        void testHillPadding() {
            RosterEntry[] roster = new RosterEntry[24];
            int[] sums = new int[10];

            Arrays.setAll(roster, slot -> row(slot, slot == 0 ? 0 : 1, Participation.PRESENT, score(0, slot == 0 ? 100 : 1)));
            for (RosterEntry player : roster) sums[player.seat().team()] += player.score().third();

            List<Integer> seconds = Arrays.stream(sums).boxed().toList();

            // One second of it can be lost in rounding, not twenty four.
            Assertions.assertTrue(isPlausible(KING_OF_THE_HILL, 1, false, 3, ResultConstants.HILL_LIMIT, seconds, 0, roster));
            Assertions.assertFalse(isPlausible(KING_OF_THE_HILL, 1, false, 4, ResultConstants.HILL_LIMIT, seconds, 0, roster));
        }

        @Test
        @DisplayName("A team's score is that of its players, and a little more for those who left")
        void testTeamScores() {
            RosterEntry first = row(0, 0, Participation.PRESENT, new Score(0, 0, 0, 3, 0, 0));
            RosterEntry second = row(1, 1, Participation.PRESENT, score(0, 0));
            RosterEntry gone = row(1, 1, Participation.LEFT, score(0, 0));

            // The captures belong to the first team.
            Assertions.assertTrue(isPlausible(CAPTURE_THE_FLAG, 1, false, 3, ResultConstants.FLAG_LIMIT, List.of(3, 0, 0, 0, 0, 0, 0, 0, 0, 0), 0, first, second));
            Assertions.assertFalse(isPlausible(CAPTURE_THE_FLAG, 1, false, 3, ResultConstants.FLAG_LIMIT, List.of(0, 3, 0, 0, 0, 0, 0, 0, 0, 0), 1, first, second));

            // Whoever left may have scored after its last row.
            Assertions.assertTrue(isPlausible(CAPTURE_THE_FLAG, 1, false, 0, ResultConstants.TIME_LIMIT, List.of(3, 4, 0, 0, 0, 0, 0, 0, 0, 0), 1, first, gone));
            Assertions.assertFalse(isPlausible(CAPTURE_THE_FLAG, 1, false, 0, ResultConstants.TIME_LIMIT, List.of(3, 99, 0, 0, 0, 0, 0, 0, 0, 0), 1, first, gone));

            // Nobody plays for the third team.
            Assertions.assertFalse(isPlausible(CAPTURE_THE_FLAG, 1, false, 0, ResultConstants.TIME_LIMIT, List.of(3, 0, 4, 0, 0, 0, 0, 0, 0, 0), 2, first, gone));
        }
    }
}
