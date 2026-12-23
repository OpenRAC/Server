package com.openrac.hub.ranking;

import com.openrac.common.database.stats.LadderPage;
import com.openrac.common.database.stats.LadderPosition;
import com.openrac.common.database.stats.LadderRow;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.system.constants.StatsConstants;

/**
 * Writes ladder answers as the game's stats packet lays them out.
 */

public final class LadderBuffer extends OutputBuffer {
    private final int columns;

    /**
     * Creates a buffer for full rows.
     */

    public LadderBuffer() {
        this(StatsConstants.MAX_LADDER_STATS);
    }

    /**
     * Creates a buffer for shorter rows, where even the largest page must fit one reply.
     * @param columns The most values of each row.
     */

    public LadderBuffer(int columns) {
        this.columns = columns;
    }

    /**
     * Writes ladder values as a count byte and the values.
     * @param stats The values, or null for none.
     */

    public void writeStats(int[] stats) {
        int count = stats == null ? 0 : Math.min(columns, stats.length);

        writeUnsignedByte(count);

        for (int i = 0; i < count; i++) writeInt(stats[i]);
    }

    /**
     * @param page The rows, and how many the whole ladder has.
     */

    public void writePage(LadderPage page) {
        writeInt(page.total());
        writeUnsignedByte(page.rows().size());

        for (LadderRow row : page.rows()) {
            writeInt(row.position());
            writeLong(row.accountId());
            writeString(row.name());
            writeStats(row.stats());
        }
    }

    /**
     * @param position Where an account stands, and how many accounts the ladder has.
     */

    public void writePosition(LadderPosition position) {
        writeInt(position.position());
        writeInt(position.total());
    }
}
