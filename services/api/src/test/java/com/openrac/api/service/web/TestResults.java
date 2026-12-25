package com.openrac.api.service.web;

import com.openrac.common.database.Sql;
import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.model.results.HostElection;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.RosterEntry;
import com.openrac.common.model.results.Score;
import com.openrac.common.model.results.Seat;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;

import java.security.GeneralSecurityException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Stores duels signed by a trusted server, the way the hub does after checking them.
 */

final class TestResults {
    private static final long END = 1_760_000_000_000L;
    private static final long LENGTH = 60_000;
    private static final int WINNER_SLOT = 1;
    private static final int LOSER_SLOT = 23;
    private final Sql sql;
    private final ServerKey issuer = TestKeys.create();

    /**
     * @param sql The database with the signed results.
     * @throws GeneralSecurityException If the server's key cannot be made.
     */

    TestResults(Sql sql) throws GeneralSecurityException {
        this.sql = sql;
    }

    /**
     * Stores a duel that ended 5 kills to 3.
     * @param number Tells the duels apart. Each ends an hour after the one before.
     * @param mode The game mode.
     * @param winner The winner's account.
     * @param loser The loser's account.
     * @param young Whether the loser's account was new.
     * @return The match's id.
     */

    String insertDuel(int number, int mode, long winner, long loser, boolean young) {
        UUID id = new UUID(0, number);
        long end = END + number * 3_600_000L;
        Match match = new Match(id, issuer.publicKey(), 44, mode, 0, true, 5, end - LENGTH, end, List.of(new HostElection(1, 1)), 1, 0, 0, WINNER_SLOT,
                List.of(createRow(WINNER_SLOT, winner, 5, 3, 0), createRow(LOSER_SLOT, loser, 3, 5, 0)));

        SignedResult signed = new SignedResult(match, issuer.sign(SignedResult.createBody(match)));
        sql.update("INSERT INTO signed_results VALUES (?, ?, ?, ?)", id, issuer.publicKey(), end, signed.serialize());
        sql.update("INSERT INTO result_weights VALUES (?, ?)", id, young ? 1 << LOSER_SLOT : 0);
        return id.toString();
    }

    /**
     * Stores a duel of King of the Hill in Deadlocked, 40 seconds to 20.
     * @param number Tells the duels apart.
     * @param winner The winner's account.
     * @param loser The loser's account.
     */

    void insertArenaDuel(int number, long winner, long loser) {
        UUID id = new UUID(1, number);
        long end = END + number * 3_600_000L;
        Match match = new Match(OnlineGame.DEADLOCKED, id, issuer.publicKey(), 54, 3, 0, true, 0, end - LENGTH, end, List.of(new HostElection(1, 1)), 1,
                Collections.nCopies(10, 0), WINNER_SLOT, List.of(createRow(WINNER_SLOT, winner, 5, 3, 40), createRow(LOSER_SLOT, loser, 3, 5, 20)));

        SignedResult signed = new SignedResult(match, issuer.sign(SignedResult.createBody(match)));
        sql.update("INSERT INTO signed_results VALUES (?, ?, ?, ?)", id, issuer.publicKey(), end, signed.serialize());
        sql.update("INSERT INTO result_weights VALUES (?, 0)", id);
    }

    /**
     * @param slot The player's slot, which is also its side.
     * @param account The player's account.
     * @param kills Kills.
     * @param deaths Deaths.
     * @param points Points of the mode.
     * @return A player who stayed to the end.
     */

    private static RosterEntry createRow(int slot, long account, int kills, int deaths, int points) {
        Seat seat = new Seat(slot, slot, 0, -1, account, PlayerKeys.hash("player " + account));
        return new RosterEntry(seat, (int) LENGTH, Participation.PRESENT, new Score(kills, deaths, 0, 0, 0, points));
    }
}
