package com.openrac.server.game.rac4;

import com.openrac.common.model.results.Score;
import com.openrac.common.net.packets.model.rac4.GameMode;
import com.openrac.server.game.match.Observation;
import com.openrac.server.system.constants.Rac4Constants;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the end of a match from Deadlocked's own packets, whose lengths the relay has checked.
 */

final class MatchEnd {
    private MatchEnd() {}

    /**
     * @param packet The match's last state, in the game's byte order.
     * @param wide The players past the tenth, or null.
     * @param mode The game mode.
     * @param individual Whether everybody plays alone.
     * @return What the game told its players. Only Conquest's packet has the teams' scores.
     */

    static Observation read(ByteBuffer packet, ByteBuffer wide, GameMode mode, boolean individual) {
        List<Integer> teams = new ArrayList<>();
        List<Score> scores = new ArrayList<>();

        readTables(scores, packet, Rac4Constants.MATCH_TABLES_OFFSET, Rac4Constants.OWN_SLOTS, mode);

        // Wide parties send the other players ahead of it.
        if (wide != null) readTables(scores, wide, 1, wide.get(0) - Rac4Constants.OWN_SLOTS, mode);

        // The other modes add their teams up from the players.
        if (mode == GameMode.CONQUEST)
            for (int i = 0; i < Rac4Constants.TEAMS; i++) teams.add(readShort(packet, Rac4Constants.MATCH_TEAM_SCORES_OFFSET + Short.BYTES * i));

        return new Observation(Byte.toUnsignedInt(packet.get(Rac4Constants.MATCH_REASON_OFFSET)),
                packet.getInt(individual ? Rac4Constants.MATCH_WINNING_PLAYER_OFFSET : Rac4Constants.MATCH_WINNING_TEAM_OFFSET), teams, scores);
    }

    /**
     * Reads the players of one half, whose tables follow each other.
     * @param scores The scores so far.
     * @param data The packet.
     * @param base Where its first table starts.
     * @param count How many players it has.
     * @param mode The game mode.
     */

    private static void readTables(List<Score> scores, ByteBuffer data, int base, int count, GameMode mode) {
        for (int i = 0; i < count; i++) {
            int kills = readShort(data, base + Rac4Constants.KILLS_COLUMN * count + Short.BYTES * i);
            int deaths = readShort(data, base + Rac4Constants.DEATHS_COLUMN * count + Short.BYTES * i);
            int suicides = readShort(data, base + Rac4Constants.SUICIDES_COLUMN * count + Short.BYTES * i);
            int captures = Byte.toUnsignedInt(data.get(base + Rac4Constants.CAPTURES_COLUMN * count + i));
            int saves = Byte.toUnsignedInt(data.get(base + Rac4Constants.SAVES_COLUMN * count + i));

            // Each mode has one more column of its own.
            int points = switch (mode) {
                case CONQUEST -> readShort(data, base + Rac4Constants.CONQUEST_COLUMN * count + Short.BYTES * i);
                case KING_OF_THE_HILL -> readSeconds(data, base + Rac4Constants.HILL_COLUMN * count + Float.BYTES * i);
                case JUGGERNAUT -> readSeconds(data, base + Rac4Constants.JUGGERNAUT_COLUMN * count + Float.BYTES * i);
                case CAPTURE_THE_FLAG, DEATHMATCH -> 0;
            };

            scores.add(new Score(kills, deaths, suicides, captures, saves, points));
        }
    }

    /**
     * @param data The packet.
     * @param offset Where the count is.
     * @return The count. The game keeps it signed, and a report has none below zero.
     */

    private static int readShort(ByteBuffer data, int offset) {
        return Math.max(0, data.getShort(offset));
    }

    /**
     * @param data The packet.
     * @param offset Where the time is.
     * @return Its whole seconds, as many as a result can hold.
     */

    private static int readSeconds(ByteBuffer data, int offset) {
        return Math.clamp((int) data.getFloat(offset), 0, Short.toUnsignedInt((short) -1));
    }
}
