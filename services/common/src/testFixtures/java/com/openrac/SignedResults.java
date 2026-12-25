package com.openrac;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.model.results.HostElection;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.RosterEntry;
import com.openrac.common.model.results.Score;
import com.openrac.common.model.results.Seat;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.utils.auth.ServerKey;

import java.util.List;
import java.util.UUID;

/**
 * Really signed results for the tests of the hub's and a server's ranking.
 */

public final class SignedResults {
    public static final long NOW = 1_760_000_000_000L;

    // Accounts 10 and 20.
    public static final String FIRST_KEY = "12".repeat(32);
    public static final String SECOND_KEY = "34".repeat(32);

    private SignedResults() {}

    /**
     * Signs a deathmatch between the two players and a guest beside the first.
     * @param key The server's key.
     * @param id The match's id.
     * @param end When it ended, in UTC milliseconds.
     * @param kills The first player's kills, and the second one's deaths.
     * @param winner The slot that won.
     * @return The signed match.
     */

    public static SignedResult create(ServerKey key, UUID id, long end, int kills, int winner) {
        List<RosterEntry> rows = List.of(
                new RosterEntry(new Seat(1, 1, 0, -1, 10, FIRST_KEY), 45_000, Participation.PRESENT, new Score(kills, 3, 0, 0, 0, 0)),
                new RosterEntry(new Seat(10, 1, 1, -1, 0, SignedResult.GUEST), 45_000, Participation.PRESENT, Score.ZERO),
                new RosterEntry(new Seat(23, 3, 0, -1, 20, SECOND_KEY), 44_000, Participation.PRESENT, new Score(3, kills, 1, 9, 8, 7)));
        Match match = new Match(id, key.publicKey(), 41, 2, 0, true, 5, end - 60_000, end, List.of(new HostElection(4, 1)), 1, 0, 0, winner, rows);

        return new SignedResult(match, key.sign(SignedResult.createBody(match)));
    }

    /**
     * Signs a King of the Hill match of Deadlocked between the two players' teams.
     * @param key The server's key.
     * @param id The match's id.
     * @param end When it ended, in UTC milliseconds.
     * @param kills The second player's kills, and the first one's deaths. Its team also had the hill.
     * @return The signed match, which the second player won.
     */

    public static SignedResult createArena(ServerKey key, UUID id, long end, int kills) {
        List<RosterEntry> rows = List.of(
                new RosterEntry(new Seat(0, 0, 0, 0, 10, FIRST_KEY), 45_000, Participation.PRESENT, new Score(0, kills, 0, 0, 0, 2)),
                new RosterEntry(new Seat(11, 3, 0, 1, 20, SECOND_KEY), 44_000, Participation.PRESENT, new Score(kills, 0, 0, 0, 0, 40)));
        Match match = new Match(OnlineGame.DEADLOCKED, id, key.publicKey(), 54, 3, 1, false, 0, end - 60_000, end, List.of(new HostElection(0, 0)), 1,
                List.of(2, 40, 0, 0, 0, 0, 0, 0, 0, 0), 1, rows);

        return new SignedResult(match, key.sign(SignedResult.createBody(match)));
    }
}
