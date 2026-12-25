package com.openrac.api.service.web;

import com.openrac.api.model.message.web.WebDeadlockedStatsResponse;
import com.openrac.api.model.message.web.WebScoreResponse;
import com.openrac.api.model.message.web.WebStandingResponse;
import com.openrac.api.model.message.web.WebStatsResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.WebDirectoryConstants;
import com.openrac.common.database.web.WebPlayerRow;
import com.openrac.common.database.web.WebScoreRow;
import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.model.web.WebClan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Ranks players and clans by their points, and adds up one player's totals.
 */

public final class WebLeaderboardService {
    private static final Comparator<Entry> highestFirst = Comparator.comparingLong((Entry entry) -> entry.score.points()).reversed()
            .thenComparingLong(Entry::id);
    private final WebClanService clans;

    /**
     * @param clans Names the clans.
     */

    public WebLeaderboardService(WebClanService clans) {
        this.clans = clans;
    }

    /**
     * @param viewer Who reads it.
     * @param game The game.
     * @param board The board, one the game has.
     * @param search Part of a name or tag, or empty.
     * @return Every matching place, highest first. Ranks ignore the search.
     */

    public List<WebStandingResponse> getStandings(WebViewer viewer, OnlineGame game, Leaderboard board, String search) {
        // A longer text matches no name or tag.
        if (search.length() > WebDirectoryConstants.MAX_SEARCH_LENGTH) throw ApiException.invalid();

        List<Entry> players = findPlayers(viewer, viewer.getGames().findScores(game, board.getMode(game)));

        // The clan board adds up the players of the overall board.
        List<Entry> entries = board == Leaderboard.CLANS ? findClans(viewer, players) : players;
        return rank(entries.stream().sorted(highestFirst).toList(), search.toLowerCase(Locale.ROOT));
    }

    /**
     * @param viewer Who reads it.
     * @param accountId A player whose profile the reader may see.
     * @return Its totals on every board of every game, zeros included.
     */

    public WebStatsResponse getTotals(WebViewer viewer, long accountId) {
        Map<Leaderboard, WebScoreResponse> arsenal = findTotals(viewer, accountId, OnlineGame.UP_YOUR_ARSENAL);
        Map<Leaderboard, WebScoreResponse> deadlocked = findTotals(viewer, accountId, OnlineGame.DEADLOCKED);

        return new WebStatsResponse(arsenal.get(Leaderboard.OVERALL), arsenal.get(Leaderboard.SIEGE), arsenal.get(Leaderboard.CTF),
                arsenal.get(Leaderboard.DEATHMATCH), new WebDeadlockedStatsResponse(deadlocked.get(Leaderboard.OVERALL), deadlocked.get(Leaderboard.CONQUEST),
                deadlocked.get(Leaderboard.CTF), deadlocked.get(Leaderboard.DEATHMATCH), deadlocked.get(Leaderboard.KING_OF_THE_HILL),
                deadlocked.get(Leaderboard.JUGGERNAUT)));
    }

    /**
     * @param viewer Who reads it.
     * @param accountId A player.
     * @param game A game.
     * @return Its totals on each of the game's boards.
     */

    private Map<Leaderboard, WebScoreResponse> findTotals(WebViewer viewer, long accountId, OnlineGame game) {
        Map<Leaderboard, WebScoreResponse> totals = new EnumMap<>(Leaderboard.class);

        for (Leaderboard board : Leaderboard.values()) {
            // Clans have totals of their own.
            if (board == Leaderboard.CLANS || board.getMode(game) == WebDirectoryConstants.NO_MODE) continue;

            totals.put(board, WebScoreResponse.of(viewer.getGames().findScores(game, board.getMode(game)).getOrDefault(accountId, WebScoreRow.EMPTY)));
        }

        return totals;
    }

    /**
     * @param viewer Who reads it.
     * @param scores Totals by account.
     * @return The players on the board, in no particular order.
     */

    private List<Entry> findPlayers(WebViewer viewer, Map<Long, WebScoreRow> scores) {
        List<Entry> entries = new ArrayList<>();

        for (WebPlayerRow player : viewer.getRankedPlayers()) {
            WebScoreRow score = scores.get(player.accountId());

            // An unplayed account has no place on this board.
            if (score != null) entries.add(new Entry(player.accountId(), null, player.name(), player.getTag(), score));
        }

        return entries;
    }

    /**
     * @param viewer Who reads it.
     * @param players The players on the overall board.
     * @return The clans with at least one of them. A hidden player never shows through a clan total.
     */

    private List<Entry> findClans(WebViewer viewer, List<Entry> players) {
        Map<Long, WebScoreRow> scores = new HashMap<>();
        for (Entry player : players) scores.put(player.account, player.score);

        List<Entry> entries = new ArrayList<>();

        for (WebClan clan : viewer.getClans()) {
            List<WebScoreRow> members = clan.members().stream().filter(scores::containsKey).map(scores::get).toList();

            // A clan without a ranked player has no place either.
            if (!members.isEmpty()) entries.add(new Entry(null, clan.id(), clan.name(), clans.getTag(viewer, clan),
                    members.stream().reduce(WebScoreRow.EMPTY, WebScoreRow::add)));
        }

        return entries;
    }

    /**
     * @param entries Every entry, highest first.
     * @param search Part of a name or tag in lowercase, or empty.
     * @return The matching places.
     */

    private List<WebStandingResponse> rank(List<Entry> entries, String search) {
        List<WebStandingResponse> standings = new ArrayList<>();
        int rank = 0;

        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);

            // Tied points receive the same place.
            if (i == 0 || entries.get(i - 1).score.points() != entry.score.points()) rank = i + 1;

            // Places are counted before the search hides anyone.
            if (entry.matches(search)) standings.add(entry.toResponse(rank));
        }

        return standings;
    }

    /**
     * A player or clan before ranking.
     * @param account The player, or null for a clan.
     * @param clan The clan, or null for a player.
     * @param name Its name.
     * @param tag Its tag.
     * @param score Its totals.
     */

    private record Entry(Long account, Long clan, String name, String tag, WebScoreRow score) {

        /**
         * @return The id that orders ties.
         */

        private long id() {
            // An entry is one or the other.
            return account == null ? clan : account;
        }

        /**
         * @param search A text in lowercase, or empty.
         * @return Whether the name or the tag contains it.
         */

        private boolean matches(String search) {
            return name.toLowerCase(Locale.ROOT).contains(search) || tag.toLowerCase(Locale.ROOT).contains(search);
        }

        /**
         * @param rank Its place.
         * @return The place as the website reads it.
         */

        private WebStandingResponse toResponse(int rank) {
            return new WebStandingResponse(account, clan, name, tag, rank, score.games(), score.wins(), score.kills(), score.deaths(), score.points());
        }
    }
}
