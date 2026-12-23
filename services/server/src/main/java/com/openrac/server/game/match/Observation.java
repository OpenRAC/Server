package com.openrac.server.game.match;

import com.openrac.common.model.results.Score;
import com.openrac.server.system.constants.MatchConstants;
import com.openrac.server.system.constants.Rac3Constants;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * The state of a match, as the host reports it or as the game broadcasts it at the end.
 * @param reason Why the match ended, 0 while it runs.
 * @param objective The winning player or team as the game counts it, -1 for none.
 * @param blue The blue team's score.
 * @param red The red team's score.
 * @param scores Every column of the scoreboard, by slot.
 */

public record Observation(int reason, int objective, int blue, int red, List<Score> scores) {
    /**
     * Copies the scores, so two observations compare by value.
     */

    public Observation {
        scores = List.copyOf(scores);
    }

    /**
     * Reads a host's report.
     * @param body The report.
     * @param width How many score columns it must have.
     * @return The observation.
     */

    public static Observation read(ByteBuffer body, int width) {
        // The caller has checked both already.
        if (body.remaining() != MatchConstants.OBSERVATION_HEADER_BYTES + width * MatchConstants.SCORE_BYTES || body.get() != width)
            throw new IllegalArgumentException("width");

        int reason = Byte.toUnsignedInt(body.get());
        int objective = body.getInt();
        int blue = Short.toUnsignedInt(body.getShort());
        int red = Short.toUnsignedInt(body.getShort());
        List<Score> scores = new ArrayList<>(width);

        for (int i = 0; i < width; i++) scores.add(Score.read(body));

        return new Observation(reason, objective, blue, red, scores);
    }

    /**
     * Reads the end of a match from the game's own packets, whose lengths the relay has checked.
     * @param packet The end of match packet, in the game's byte order.
     * @param wide The columns past the eighth, or null in a room of eight.
     * @return The observation.
     */

    public static Observation readBroadcast(ByteBuffer packet, ByteBuffer wide) {
        List<Score> scores = new ArrayList<>();

        readColumns(scores, packet, MatchConstants.BROADCAST_SCORES_OFFSET, MatchConstants.MIN_COLUMNS);

        // Wide parties send the other columns ahead of it.
        if (wide != null) readColumns(scores, wide, 1, wide.get(0) - MatchConstants.MIN_COLUMNS);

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
     * @return Whether it names a way a match can end.
     */

    boolean isEnd() {
        return reason >= 1 && reason <= Rac3Constants.MATCH_REASONS;
    }

    /**
     * @return Whether it is one from a running match, with neither an end nor a team score.
     */

    boolean isCheckpoint() {
        return reason == 0 && objective == -1 && blue == 0 && red == 0;
    }
}
