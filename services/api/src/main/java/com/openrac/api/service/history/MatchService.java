package com.openrac.api.service.history;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import com.openrac.api.database.Storage;
import com.openrac.api.model.message.history.EventResponse;
import com.openrac.api.model.message.history.MatchEventsResponse;
import com.openrac.api.model.message.history.MatchResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.service.network.EventService;
import com.openrac.api.system.constants.HistoryConstants;
import com.openrac.api.utils.GameNames;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.history.MatchFilter;
import com.openrac.common.database.history.ObservedMatchDao;
import com.openrac.common.database.history.ObservedMatchRow;
import com.openrac.common.database.stats.GameRow;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.party.GameResult;
import com.openrac.common.system.constants.DatabaseConstants;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Shows finished matches from both places that know of them: the scoreboards servers send in, and
 * the matches this service saw end itself.
 */

public final class MatchService {
    private final Storage storage;
    private final EventService events;

    /**
     * @param storage Holds the scoreboards.
     * @param events Knows what happened during a match.
     */

    public MatchService(Storage storage, EventService events) {
        this.storage = storage;
        this.events = events;
    }

    /**
     * @param sql The request's transaction.
     * @param filter Which matches to show.
     * @param limit The most matches.
     * @return They, the latest first.
     */

    public List<MatchResponse> getMatches(Sql sql, MatchFilter filter, int limit) {
        List<FinishedMatch> matches = new ArrayList<>(findReported(sql, filter, limit));
        matches.addAll(findObserved(sql, filter, limit));
        return matches.stream().sorted(Comparator.comparingLong(FinishedMatch::ended).reversed()).limit(limit).map(FinishedMatch::match).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param id A match, whose prefix says where it is kept.
     * @return It.
     */

    public MatchResponse getMatch(Sql sql, String id) {
        boolean observed = id.startsWith(HistoryConstants.OBSERVED_PREFIX);
        long number = RequestBody.parseId(observed ? id.substring(HistoryConstants.OBSERVED_PREFIX.length()) : id);
        MatchFilter filter = new MatchFilter(number, "", DatabaseConstants.ANY, DatabaseConstants.ANY, 0, System.currentTimeMillis() + 1, 0);
        List<FinishedMatch> matches = observed ? findObserved(sql, filter, 1) : findReported(sql, filter, 1);
        return matches.stream().findFirst().orElseThrow(ApiException::missing).match();
    }

    /**
     * @param sql The request's transaction.
     * @param filter Which matches to find.
     * @param limit The most matches.
     * @return Those with a scoreboard.
     */

    private List<FinishedMatch> findReported(Sql sql, MatchFilter filter, int limit) {
        return storage.getGames(sql).findAll(filter, limit).stream().map(game -> new FinishedMatch(game.ended(), describe(game))).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param filter Which matches to find.
     * @param limit The most matches.
     * @return Those this service saw end.
     */

    private List<FinishedMatch> findObserved(Sql sql, MatchFilter filter, int limit) {
        List<FinishedMatch> matches = new ArrayList<>();
        for (ObservedMatchRow row : new ObservedMatchDao(sql).findAll(filter, limit)) {
            JsonArray players = JsonParser.parseString(row.participants()).getAsJsonArray();
            // The query compares text, so account 12 also finds 123.
            if (filter.account() == 0 || hasPlayer(players, filter.account())) matches.add(new FinishedMatch(row.ended(), describe(sql, row, players)));
        }
        return matches;
    }

    /**
     * @param players Everyone who took part.
     * @param account An account.
     * @return Whether it is among them.
     */

    private static boolean hasPlayer(JsonArray players, long account) {
        for (JsonElement player : players) if (player.getAsJsonObject().get("account").getAsLong() == account) return true;

        return false;
    }

    /**
     * @param game A match with a scoreboard.
     * @return It as staff see it. Scoreboards say nothing about the match's events.
     */

    private static MatchResponse describe(GameRow game) {
        GameResult result = game.result();
        return new MatchResponse(Long.toString(game.id()), TimeUtils.toIso(game.ended()), result.family(), result.map(), result.mode(),
                GameNames.describe(result.family(), result.map(), result.mode()), game.region(), game.server(), result.name(), result.winningTeam(),
                result.duration(), result.players(), describe(List.of()));
    }

    /**
     * @param sql The request's transaction.
     * @param match A match this service saw end.
     * @param players Everyone who took part.
     * @return It as staff see it.
     */

    private MatchResponse describe(Sql sql, ObservedMatchRow match, JsonArray players) {
        List<EventResponse> timeline = events.getRoomEvents(sql, match.server(), match.room(), match.started(), match.ended());
        return new MatchResponse(HistoryConstants.OBSERVED_PREFIX + match.id(), TimeUtils.toIso(match.ended()), match.family(), match.map(),
                match.mode(), GameNames.describe(match.family(), match.map(), match.mode()), match.region(), match.serverName(), null, null,
                Duration.ofMillis(match.ended() - match.started()).toSeconds(), players.asList(), describe(timeline));
    }

    /**
     * @param timeline Everything that happened during a match.
     * @return What matters when the match is judged.
     */

    private static MatchEventsResponse describe(List<EventResponse> timeline) {
        List<EventResponse> rounds = filter(timeline, EventKind.INTEGRITY);
        boolean failed = rounds.stream().anyMatch(round -> round.reason().equals("MISMATCH"));
        // Missing answers prove neither success nor disagreement.
        boolean passed = !rounds.isEmpty() && rounds.stream().allMatch(round -> round.reason().equals("PASS"));
        return new MatchEventsResponse(rounds, failed ? "FAILED" : passed ? "PASS" : "UNKNOWN", filter(timeline, EventKind.DISCONNECT),
                filter(timeline, EventKind.HOST_MIGRATION));
    }

    /**
     * @param timeline Everything that happened during a match.
     * @param kind A kind of event.
     * @return The events of that kind.
     */

    private static List<EventResponse> filter(List<EventResponse> timeline, EventKind kind) {
        return timeline.stream().filter(event -> event.type().equals(kind.name())).toList();
    }

    /**
     * A match from either place, with what both lists are merged by.
     * @param ended When it ended, in milliseconds since 1970.
     * @param match It as staff see it.
     */

    private record FinishedMatch(long ended, MatchResponse match) {}
}
