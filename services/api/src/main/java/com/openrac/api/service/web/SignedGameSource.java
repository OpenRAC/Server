package com.openrac.api.service.web;

import com.openrac.common.database.web.WebGamePlayerRow;
import com.openrac.common.database.web.WebGameRow;
import com.openrac.common.database.web.WebScoreRow;
import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.RosterEntry;
import com.openrac.common.ranking.Rankings;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Games signed by a trusted server, ranked by the same rules as the game's own ladder.
 */

final class SignedGameSource extends ListedGameSource {
    private final List<Match> matches;
    private final Map<UUID, Integer> weights;

    /**
     * @param matches The accepted results.
     * @param weights The new accounts of each match, whose points count less.
     */

    SignedGameSource(List<Match> matches, Map<UUID, Integer> weights) {
        this.matches = matches;
        this.weights = weights;
    }

    /**
     * @param game The game to count.
     * @param mode The mode to count, or -1 for every mode.
     * @return Each player's totals by account.
     */

    @Override
    public Map<Long, WebScoreRow> findScores(OnlineGame game, int mode) {
        Map<Long, WebScoreRow> scores = new HashMap<>();
        List<Match> played = matches.stream().filter(match -> match.game() == game).toList();
        Rankings rankings = Rankings.rebuild(played, match -> weights.get(match.id()), mode);

        rankings.getRanks().forEach((account, rank) ->
                scores.put(account, new WebScoreRow(rank.games(), rank.wins(), rank.kills(), rank.deaths(), rank.points())));
        return scores;
    }

    /**
     * @return Every signed game, in any order.
     */

    @Override
    protected List<WebGameRow> getGames() {
        return matches.stream().map(match -> new WebGameRow(match.id().toString(), match.game(), match.end(), match.map(), match.mode(),
                (int) Duration.ofMillis(match.end() - match.start()).toSeconds(),
                match.roster().stream().map(row -> toPlayer(match, row)).toList())).toList();
    }

    /**
     * @param match A signed result.
     * @param row One player of it.
     * @return The player's line of the scoreboard.
     */

    private static WebGamePlayerRow toPlayer(Match match, RosterEntry row) {
        boolean won = match.isComplete() && match.winner() == row.seat().getSide();
        return new WebGamePlayerRow(row.seat().account(), row.seat().team(), row.score().kills(), row.score().deaths(),
                row.score().kills() - row.score().suicides(), won);
    }
}
