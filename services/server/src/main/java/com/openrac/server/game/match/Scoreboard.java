package com.openrac.server.game.match;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.model.results.RosterEntry;
import com.openrac.common.model.results.Score;
import com.openrac.common.model.results.Seat;
import com.openrac.common.net.packets.values.Participation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The scores of a match as the host last reported them. Whoever left keeps the scores it left
 * with.
 */

final class Scoreboard {
    private final OnlineGame game;
    private final List<Seat> roster;
    private final Map<Integer, Attendance> players; // By slot in the party.
    private final Map<Seat, Score> scores = new HashMap<>();

    /**
     * Starts everybody at zero.
     * @param game The game.
     * @param roster Everybody who started the match.
     * @param players The consoles they play on.
     */

    Scoreboard(OnlineGame game, List<Seat> roster, Map<Integer, Attendance> players) {
        this.game = game;
        this.roster = roster;
        this.players = players;

        for (Seat seat : roster) scores.put(seat, Score.ZERO);
    }

    /**
     * Takes the scores of everybody still in the match.
     * @param report The report they are from.
     */

    void take(Observation report) {
        for (Seat seat : roster)
            // Players who left keep the score they had.
            if (getPlayer(seat).isPresent()) scores.put(seat, report.scores().get(seat.slot()));
    }

    /**
     * Compares a report with the play times and the scores before it.
     * @param report The report.
     * @param now Elapsed milliseconds from Clock.now().
     * @return Whether everybody present could have scored that much.
     */

    boolean isPlausible(Observation report, long now) {
        for (Seat seat : roster) {
            Score score = report.scores().get(seat.slot());

            // Nobody reads the column of a player who left.
            if (!getPlayer(seat).isPresent()) continue;

            // Scores only grow, and no faster than anybody could play.
            if (!score.isPlausible(getPlayer(seat).getPlayed(now), game) || !score.isAfter(scores.get(seat))) return false;
        }

        return true;
    }

    /**
     * Puts the players' rows of a result together.
     * @param end The agreed end, or null when the match stopped without one.
     * @param now Elapsed milliseconds from Clock.now().
     * @return Each player's play time, how it left and its scores.
     */

    List<RosterEntry> createRows(Observation end, long now) {
        return roster.stream().map(seat -> createRow(seat, end, now)).toList();
    }

    /**
     * Puts one player's row together.
     * @param seat The player's seat.
     * @param end The agreed end, or null.
     * @param now Elapsed milliseconds from Clock.now().
     * @return The row.
     */

    private RosterEntry createRow(Seat seat, Observation end, long now) {
        Attendance player = getPlayer(seat);
        boolean forfeited = end == null && player.hasActedLately(now);
        Score score = end != null && player.isPresent() ? end.scores().get(seat.slot()) : scores.get(seat);

        return new RosterEntry(seat, player.getPlayed(now), forfeited ? Participation.LEFT : player.getState(), score);
    }

    /**
     * @param seat A seat of the match.
     * @return The console that plays it.
     */

    private Attendance getPlayer(Seat seat) {
        return players.get(seat.client());
    }
}
