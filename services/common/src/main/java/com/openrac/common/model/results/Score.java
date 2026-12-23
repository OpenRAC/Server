package com.openrac.common.model.results;

import com.openrac.common.system.constants.ResultConstants;

import java.nio.ByteBuffer;

/**
 * One player's counters. The three mode-specific columns are unsigned bytes in both retail and wide
 * messages.
 * @param kills Players it killed.
 * @param deaths Times it died.
 * @param suicides Times it killed itself.
 * @param first The mode's first column.
 * @param second The mode's second column.
 * @param third The mode's third column.
 */

public record Score(int kills, int deaths, int suicides, int first, int second, int third) {
    public static final Score ZERO = new Score(0, 0, 0, 0, 0, 0);

    /**
     * @param buffer Network-order score bytes.
     * @return One score in canonical field order.
     */

    public static Score read(ByteBuffer buffer) {
        return new Score(Short.toUnsignedInt(buffer.getShort()), Short.toUnsignedInt(buffer.getShort()), Short.toUnsignedInt(buffer.getShort()),
                Byte.toUnsignedInt(buffer.get()), Byte.toUnsignedInt(buffer.get()), Byte.toUnsignedInt(buffer.get()));
    }

    /**
     * Writes one score in canonical field order.
     * @param buffer Destination buffer.
     */

    public void write(ByteBuffer buffer) {
        buffer.putShort((short) kills).putShort((short) deaths).putShort((short) suicides)
                .put((byte) first).put((byte) second).put((byte) third);
    }

    /**
     * @return What it adds to its side's total in a deathmatch.
     */

    public int getPoints() {
        return kills - suicides;
    }

    /**
     * @param millis Time present in the match.
     * @return Whether these counters fit the time played.
     */

    public boolean isPlausible(long millis) {
        long limit = Math.min(ResultConstants.MAX_COUNTER, ResultConstants.FREE_COUNTS + millis / ResultConstants.MS_PER_COUNT);

        return kills >= 0 && kills <= limit && deaths >= 0 && deaths <= limit && suicides >= 0 && suicides <= deaths
                && isByte(first) && isByte(second) && isByte(third);
    }

    /**
     * @param prior A previously accepted score.
     * @return Whether the cumulative counters could follow the checkpoint.
     */

    public boolean isAfter(Score prior) {
        return kills >= prior.kills && deaths >= prior.deaths && suicides >= prior.suicides;
    }

    /**
     * @param value A mode-specific column.
     * @return Whether it fits its unsigned byte.
     */

    private static boolean isByte(int value) {
        return value >>> Byte.SIZE == 0;
    }
}
