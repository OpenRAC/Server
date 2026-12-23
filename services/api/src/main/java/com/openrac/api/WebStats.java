package com.openrac.api;

import com.openrac.api.WebPlayers.Player;
import com.openrac.hub.database.Sql;
import com.openrac.hub.indexer.Ingest;
import com.openrac.hub.indexer.Rankings;
import com.openrac.hub.stats.MemoryStatsStore;
import com.openrac.hub.stats.StatsController;
import com.openrac.net.packets.model.Admin.WebClan;
import com.openrac.net.packets.model.GameResult;
import com.openrac.results.SignedResult;
import com.openrac.results.SignedResult.Match;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Project trusted results with the same ranking rules as the game. */

final class WebStats {
    private static final List<String> modes = List.of("siege", "ctf", "deathmatch");
    private final WebPlayers players;
    private final boolean memory;
    private final Sql sql;
    private final List<Match> signed;
    private final Map<java.util.UUID, Integer> masks;
    private final Map<String, Map<Long, Score>> boards = new HashMap<>();

    WebStats(WebPlayers players, Sql sql, boolean memory) {
        this.players = players;
        this.memory = memory;
        this.sql = sql;
        // Never combine client-reported points with a trusted ladder.
        Ingest index = memory ? Ingest.current() : null;
        masks = index == null ? Ingest.weights(sql) : index.weights();
        signed = index == null ? sql.queryAll("SELECT envelope FROM signed_results", row -> SignedResult.read(row.getBytes(1)).match())
                : index.results().stream().map(SignedResult::match).toList();
    }

    /** The hub has no seasons. Keep ranks stable across filtered pages. */

    Object board(Input in, String board) {
        String search = in.get("search").toLowerCase(Locale.ROOT);
        boolean clans = board.equals("clans");
        if (!in.get("season").isEmpty() && !in.get("season").equals("all") || search.length() > 32
                || !clans && !board.equals("overall") && !modes.contains(board)) throw Problem.invalid();

        Map<Long, Score> scores = scores(clans ? "overall" : board);
        List<Entry> rows = new ArrayList<>();
        Map<Long, Score> eligible = new HashMap<>();
        for (Player player : players.ranked()) {
            Score score = scores.get(player.id());
            // An unplayed account has no place on this board.
            if (score == null) continue;

            if (clans) eligible.put(player.id(), score);
            else rows.add(new Entry(player.id(), player.summary(), score));
        }
        if (clans) {
            for (WebClan clan : players.clans()) {
                Score total = null;
                for (long member : clan.members()) {
                    // A private player's stats cannot leak through a clan total.
                    if (!eligible.containsKey(member)) continue;

                    total = total == null ? eligible.get(member) : total.add(eligible.get(member));
                }
                if (total == null) continue;

                rows.add(new Entry(clan.id(), new HashMap<>(Map.of("clan", clan.id(), "name", clan.name(), "tag", players.tag(clan))), total));
            }
        }
        rows.sort(Comparator.comparingLong((Entry e) -> e.score.points).reversed().thenComparingLong(Entry::id));
        List<Object> result = new ArrayList<>();
        int rank = 0;
        for (int i = 0; i < rows.size(); i++) {
            Entry row = rows.get(i);
            // Tied points receive the same place.
            if (i == 0 || rows.get(i - 1).score.points != row.score.points) rank = i + 1;
            if (!contains(row.identity.get("name"), search) && !contains(row.identity.get("tag"), search)) continue;

            row.identity.put("rank", rank);
            row.identity.putAll(row.score.fields());
            result.add(row.identity);
        }
        return in.page(result);
    }

    private static boolean contains(Object field, String search) {
        return field.toString().toLowerCase(Locale.ROOT).contains(search);
    }

    /** A player without results still gets all four score panels. */

    Object totals(long id) {
        Map<String, Score> result = new LinkedHashMap<>();
        for (String board : List.of("overall", "siege", "ctf", "deathmatch")) result.put(board, scores(board).getOrDefault(id, Score.empty));

        return result;
    }

    private Map<Long, Score> scores(String board) {
        return boards.computeIfAbsent(board, key -> {
            int mode = modes.indexOf(key);
            Map<Long, Score> result = new HashMap<>();
            // Legacy-only hubs expose their own reported scoreboard totals.
            if (!signed.isEmpty()) {
                Rankings ranks = Rankings.rebuild(signed, match -> masks.get(match.id()), mode);
                ranks.snapshot().forEach((account, r) -> result.put(account, new Score(r.games(), r.wins(), r.kills(), r.deaths(), r.points())));
            } else if (memory) {
                for (MemoryStatsStore.Played game : StatsController.memory().games()) {
                    GameResult match = game.result();
                    if (!match.family().startsWith("rac3-") || mode >= 0 && match.mode() != mode) continue;

                    for (GameResult.Player p : match.players())
                        result.merge(p.accountId(), new Score(1, p.won() ? 1 : 0, p.kills(), p.deaths(), p.score()), Score::add);
                }
            } else sql.queryAll("""
                    SELECT p.account_id, COUNT(*), SUM(CASE WHEN p.won THEN 1 ELSE 0 END), SUM(p.kills), SUM(p.deaths), SUM(p.score)
                    FROM game_players p JOIN games g ON g.id = p.game_id
                    WHERE p.account_id IS NOT NULL AND g.family LIKE 'rac3-%' AND (? = -1 OR g.mode = ?)
                    GROUP BY p.account_id
                    """, row -> result.put(row.getLong(1), new Score(row.getLong(2), row.getLong(3), row.getLong(4), row.getLong(5), row.getLong(6))), mode, mode);
            return result;
        });
    }

    /** Anonymous requests cannot infer that a hidden scoreboard exists. */

    Object match(String id) {
        return games(0, id, 1, 0).stream().map(this::view).filter(item -> !item.isEmpty()).findFirst().orElseThrow(Problem::missing);
    }

    /** Own history includes the caller even when the other team is hidden. */

    List<Map<String, Object>> matches(long id, int limit) {
        return games(id, "", limit, 0).stream().map(this::view).toList();
    }

    /** Fetch only this page of scoreboards plus one row to signal continuation. */

    Object history(long id, Input input) {
        return input.slice(games(id, "", input.limit() + 1, input.offset()).stream().map(this::view).toList());
    }

    /** Signed UUIDs and numeric hub results use separate namespaces. */

    private List<Game> games(long account, String key, int limit, int offset) {
        List<Game> games = new ArrayList<>();
        for (Match match : signed) {
            if (!key.isEmpty() && !key.equals(match.id().toString())) continue;
            if (account > 0 && match.roster().stream().noneMatch(r -> r.seat().account() == account)) continue;

            List<GameResult.Player> rows = match.roster().stream().map(r -> new GameResult.Player(r.seat().account(), "", r.seat().team(),
                    r.score().kills(), r.score().deaths(), r.score().kills() - r.score().suicides(), match.complete() && match.winner() == r.seat().side())).toList();
            games.add(new Game(match.id().toString(), match.end(), match.map(), match.mode(), (int) ((match.end() - match.start()) / 1000), rows));
        }

        // Select a single history source to avoid double-counting dual reports.
        if (signed.isEmpty() && memory) {
            for (MemoryStatsStore.Played game : StatsController.memory().games()) {
                GameResult result = game.result();
                if (!result.family().startsWith("rac3-")) continue;
                if (!key.isEmpty() && !key.equals(Long.toString(game.id()))) continue;
                if (account > 0 && result.players().stream().noneMatch(p -> p.accountId() == account)) continue;

                games.add(new Game(Long.toString(game.id()), game.ended(), result.map(), result.mode(), result.duration(), result.players()));
            }
        } else if (signed.isEmpty()) {
            if (!key.isEmpty() && !key.matches("[1-9][0-9]{0,17}")) throw Problem.missing();

            long id = key.isEmpty() ? 0 : Input.id(key);
            return sql.queryAll("""
                    SELECT id, ended_at, map, mode, duration_seconds FROM games g WHERE family LIKE 'rac3-%' AND (? = 0 OR id = ?) AND
                    (? = 0 OR EXISTS (SELECT 1 FROM game_players p WHERE p.game_id = g.id AND p.account_id = ?))
                    ORDER BY ended_at DESC, id LIMIT ? OFFSET ?
                    """, row -> new Game(row.getString(1), row.getTimestamp(2).getTime(), row.getInt(3), row.getInt(4), row.getInt(5),
                    sql.queryAll("SELECT account_id, team, kills, deaths, score, won FROM game_players WHERE game_id = ? ORDER BY slot",
                            p -> new GameResult.Player(p.getLong(1), "", p.getInt(2), p.getInt(3), p.getInt(4), p.getInt(5), p.getBoolean(6)), row.getLong(1))),
                    id, id, account, account, limit, offset);
        }

        return games.stream().sorted(Comparator.comparingLong(Game::ended).reversed().thenComparing(Game::id)).skip(offset).limit(limit).toList();
    }

    private Map<String, Object> view(Game game) {
        List<Object> visible = new ArrayList<>();
        for (GameResult.Player line : game.rows) {
            Player player = players.player(line.accountId());
            if (!players.matches(player)) continue;

            Map<String, Object> item = player.summary();
            item.putAll(Map.of("team", line.team(), "kills", line.kills(), "deaths", line.deaths(), "score", line.score(), "won", line.won()));
            visible.add(item);
        }
        if (visible.isEmpty()) return Map.of();

        return Map.of("id", game.id, "endedAt", Dashboard.iso(game.ended), "map", game.map, "mode", game.mode, "duration", game.duration,
                "mapName", Names.map(SignedResult.FAMILY, game.map), "modeName", Names.mode(SignedResult.FAMILY, game.map, game.mode), "players", visible);
    }

    /** Only the scoreboard, without signatures, roots or server addresses. */

    private record Game(String id, long ended, int map, int mode, int duration, List<GameResult.Player> rows) {}

    /** An eligible player or clan before search and pagination. */

    private record Entry(long id, Map<String, Object> identity, Score score) {}

    /** Numeric totals shared by profiles and standings. */

    private record Score(long games, long wins, long kills, long deaths, long points) {
        private static final Score empty = new Score(0, 0, 0, 0, 0);

        Score add(Score other) {
            return new Score(games + other.games, wins + other.wins, kills + other.kills, deaths + other.deaths, points + other.points);
        }

        Map<String, Long> fields() {
            return Map.of("games", games, "wins", wins, "kills", kills, "deaths", deaths, "points", points);
        }
    }
}
