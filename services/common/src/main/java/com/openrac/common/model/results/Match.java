package com.openrac.common.model.results;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.system.constants.ResultConstants;

import java.util.List;
import java.util.UUID;

/**
 * One match of an online game as the game service saw it. Only the service supplies identities, host
 * history and times.
 * @param game The game.
 * @param id The match's random UUID.
 * @param issuer The key that signs it.
 * @param map The map, as the game numbers its levels.
 * @param mode The mode, as the game numbers them.
 * @param rules The rule bits the host chose. Deadlocked's are those of ResultConstants.
 * @param individual Whether everybody plays alone.
 * @param limit The score that ends it in the game's own unit, or 0.
 * @param start When it began, in Unix milliseconds.
 * @param end When it ended, in Unix milliseconds.
 * @param hosts Its host elections, oldest first.
 * @param reason How it ended, 0 when nobody saw a final.
 * @param teams The score of each team, blue and red first.
 * @param winner The winning side, or NOBODY. In an individual match it is a game slot.
 * @param roster Everybody who started it, by slot.
 */

public record Match(OnlineGame game, UUID id, String issuer, int map, int mode, int rules, boolean individual, int limit, long start, long end,
                    List<HostElection> hosts, int reason, List<Integer> teams, int winner, List<RosterEntry> roster) {
    /**
     * Copies the lists, since a signature covers them.
     */

    public Match {
        hosts = List.copyOf(hosts);
        teams = List.copyOf(teams);
        roster = List.copyOf(roster);
    }

    /**
     * Describes a match of Up Your Arsenal, which has two teams with a score.
     * @param id The match's random UUID.
     * @param issuer The key that signs it.
     * @param map The map, as the game numbers its levels.
     * @param mode The mode: 0 siege, 1 capture the flag, 2 deathmatch.
     * @param rules The rule bits the host chose.
     * @param individual Whether everybody plays alone.
     * @param limit The score that ends it, or 0.
     * @param start When it began, in Unix milliseconds.
     * @param end When it ended, in Unix milliseconds.
     * @param hosts Its host elections, oldest first.
     * @param reason How it ended, 0 when nobody saw a final.
     * @param blue The blue team's score.
     * @param red The red team's score.
     * @param winner The winning side, or NOBODY.
     * @param roster Everybody who started it, by slot.
     */

    public Match(UUID id, String issuer, int map, int mode, int rules, boolean individual, int limit, long start, long end,
                 List<HostElection> hosts, int reason, int blue, int red, int winner, List<RosterEntry> roster) {
        this(OnlineGame.UP_YOUR_ARSENAL, id, issuer, map, mode, rules, individual, limit, start, end, hosts, reason, List.of(blue, red), winner, roster);
    }

    /**
     * @return The match's length in milliseconds.
     */

    long getDuration() {
        return end - start;
    }

    /**
     * @return The blue team's score.
     */

    public int blue() {
        return teams.getFirst();
    }

    /**
     * @return The red team's score.
     */

    public int red() {
        return teams.get(1);
    }

    /**
     * @return Whether a corroborated final ended the match.
     */

    public boolean isComplete() {
        return reason != ResultConstants.UNFINISHED;
    }

    /**
     * @param now Unix milliseconds.
     * @return Whether it can have happened as described.
     */

    public boolean isPlausible(long now) {
        return new MatchValidator(this).isPlausible(now);
    }
}
