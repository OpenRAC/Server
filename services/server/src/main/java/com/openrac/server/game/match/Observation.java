package com.openrac.server.game.match;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.model.results.DeadlockedRules;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.MatchRules;
import com.openrac.common.model.results.RosterEntry;
import com.openrac.common.model.results.Score;
import com.openrac.server.system.constants.MatchConstants;
import com.openrac.server.system.constants.Rac3Constants;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * The state of a match, as the host reports it or as the game broadcasts it at the end.
 * @param reason Why the match ended, 0 while it runs.
 * @param objective The winning player or team as the game counts it, -1 for none.
 * @param teams The score of each team, blue and red first. Empty when the game told no one.
 * @param scores Every column of the scoreboard, by slot.
 */

public record Observation(int reason, int objective, List<Integer> teams, List<Score> scores) {
    /**
     * Copies the lists, so two observations compare by value.
     */

    public Observation {
        teams = List.copyOf(teams);
        scores = List.copyOf(scores);
    }

    /**
     * Describes the state of a match with two teams.
     * @param reason Why the match ended, 0 while it runs.
     * @param objective The winning player or team as the game counts it, -1 for none.
     * @param blue The blue team's score.
     * @param red The red team's score.
     * @param scores Every column of the scoreboard, by slot.
     */

    public Observation(int reason, int objective, int blue, int red, List<Score> scores) {
        this(reason, objective, List.of(blue, red), scores);
    }

    /**
     * Reads a host's report.
     * @param body The report.
     * @param width How many score columns it must have.
     * @param game The game it is from.
     * @return The observation.
     */

    static Observation read(ByteBuffer body, int width, OnlineGame game) {
        // The caller has checked both already.
        if (body.remaining() != getSize(width, game) || body.get() != width)
            throw new IllegalArgumentException("width");

        int reason = Byte.toUnsignedInt(body.get());
        int objective = body.getInt();
        List<Integer> teams = new ArrayList<>(game.getTeamScores());
        List<Score> scores = new ArrayList<>(width);

        for (int i = 0; i < game.getTeamScores(); i++) teams.add(Short.toUnsignedInt(body.getShort()));
        for (int i = 0; i < width; i++) scores.add(Score.read(body, game));

        return new Observation(reason, objective, teams, scores);
    }

    /**
     * Reads the end of a match from Up Your Arsenal's own packets, whose lengths the relay has checked.
     * @param packet The end of match packet, in the game's byte order.
     * @param wide The columns past the eighth, or null in a room of eight.
     * @return The observation.
     */

    public static Observation readBroadcast(ByteBuffer packet, ByteBuffer wide) {
        List<Score> scores = new ArrayList<>();

        readColumns(scores, packet, MatchConstants.BROADCAST_SCORES_OFFSET, Rac3Constants.RETAIL_CLIENTS);

        // Wide parties send the other columns ahead of it.
        if (wide != null) readColumns(scores, wide, 1, wide.get(0) - Rac3Constants.RETAIL_CLIENTS);

        return new Observation(Byte.toUnsignedInt(packet.get(Rac3Constants.MATCH_REASON_OFFSET)),
                packet.getInt(MatchConstants.BROADCAST_OBJECTIVE_OFFSET), Short.toUnsignedInt(packet.getShort(MatchConstants.BROADCAST_BLUE_OFFSET)),
                Short.toUnsignedInt(packet.getShort(MatchConstants.BROADCAST_RED_OFFSET)), scores);
    }

    /**
     * Reads score columns the way the game stores them: kills and deaths in pairs, then one array
     * per other value.
     * @param scores The scores so far.
     * @param data The packet.
     * @param base Where its first array starts.
     * @param count How many columns it has.
     */

    private static void readColumns(List<Score> scores, ByteBuffer data, int base, int count) {
        for (int i = 0; i < count; i++) {
            int kills = Short.toUnsignedInt(data.getShort(base + 4 * i));
            int deaths = Short.toUnsignedInt(data.getShort(base + 4 * i + 2));
            int suicides = Short.toUnsignedInt(data.getShort(base + 4 * count + 2 * i));
            int first = Byte.toUnsignedInt(data.get(base + 6 * count + i));
            int second = Byte.toUnsignedInt(data.get(base + 7 * count + i));
            int third = Byte.toUnsignedInt(data.get(base + 8 * count + i));

            scores.add(new Score(kills, deaths, suicides, first, second, third));
        }
    }

    /**
     * Names the winner as the game itself does.
     * @param game The game.
     * @param settings The settings the match started with.
     * @param rows Everybody's scores.
     * @return The winning side, or -1.
     */

    int decideWinner(OnlineGame game, MatchSettings settings, List<RosterEntry> rows) {
        return switch (game) {
            case UP_YOUR_ARSENAL -> MatchRules.decideWinner(settings.mode(), reason, blue(), red(), objective, rows);
            case DEADLOCKED -> DeadlockedRules.decideWinner(settings.mode(), reason, settings.rules(), settings.individual(), teams, objective, rows);
        };
    }

    /**
     * @param width How many score columns the party has.
     * @param game The game.
     * @return The bytes of a report.
     */

    static int getSize(int width, OnlineGame game) {
        return MatchConstants.OBSERVATION_HEADER_BYTES + game.getTeamScores() * Short.BYTES + width * Score.getSize(game);
    }

    /**
     * @return The blue team's score.
     */

    int blue() {
        return teams.getFirst();
    }

    /**
     * @return The red team's score.
     */

    int red() {
        return teams.get(1);
    }

    /**
     * @param game The game.
     * @return Whether it names a way its matches can end.
     */

    boolean isEnd(OnlineGame game) {
        return reason >= 1 && reason <= game.getLastReason();
    }

    /**
     * Tells whether a report agrees with what the players were told.
     * @param broadcast The end as the game told it, or null when it did not.
     * @param taken The slots with a player still there. The game leaves old numbers in the others,
     * which a report may leave out.
     * @return Whether they are the same, team scores aside that the game left out.
     */

    boolean isConfirmedBy(Observation broadcast, Set<Integer> taken) {
        return broadcast != null && reason == broadcast.reason && objective == broadcast.objective && scores.size() == broadcast.scores.size()
                && IntStream.range(0, scores.size()).allMatch(slot -> scores.get(slot).equals(broadcast.scores.get(slot))
                || !taken.contains(slot) && scores.get(slot).equals(Score.ZERO))
                && (broadcast.teams.isEmpty() || teams.equals(broadcast.teams));
    }

    /**
     * @param match The match with this end.
     * @return Whether the winner the game told everybody can be the one the scores give.
     */

    boolean isWonBy(Match match) {
        // Up Your Arsenal's rules use the same number for both.
        return match.game() != OnlineGame.DEADLOCKED || DeadlockedRules.isNamedBy(match, objective);
    }

    /**
     * @return Whether it is one from a running match, with neither an end nor a team score.
     */

    boolean isCheckpoint() {
        return reason == 0 && objective == -1 && teams.stream().allMatch(score -> score == 0);
    }
}
