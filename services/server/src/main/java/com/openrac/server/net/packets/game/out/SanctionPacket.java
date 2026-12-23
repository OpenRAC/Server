package com.openrac.server.net.packets.game.out;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.server.system.constants.ModerationConstants;
import com.openrac.server.utils.TextUtils;

/**
 * SANCTION: tells a player what was decided about it, by whom, why and until when.
 */

public final class SanctionPacket extends OutgoingPacket {
    /**
     * Describes a decision.
     * @param action What was decided.
     * @param author Who decided it.
     * @param reason The reason shown to the player.
     * @param until Its end in UTC milliseconds, or FOREVER.
     * @param appeal Where to appeal, empty for nowhere.
     * @param room Whether it ends with this game.
     * @param closing Whether the connection closes after it.
     */

    public SanctionPacket(Action action, String author, String reason, long until, String appeal, boolean room, boolean closing) {
        super(Packets.SANCTION.ordinal(), action.ordinal());

        writeUnsignedByte((room ? ModerationConstants.SANCTION_ROOM_FLAG : 0) | (closing ? ModerationConstants.SANCTION_CLOSING_FLAG : 0));
        writeInt(getSeconds(until));
        writeString(TextUtils.clip(author, ModerationConstants.MAX_AUTHOR_BYTES));
        writeString(TextUtils.clip(reason, ModerationConstants.MAX_REASON_BYTES));
        writeString(TextUtils.toSecureUrl(appeal));
    }

    /**
     * Works out what a client counts down.
     * @param until An end in UTC milliseconds, or FOREVER.
     * @return The seconds left, rounded up, or -1 for no end.
     */

    static int getSeconds(long until) {
        // The client shows a permanent sanction without a clock.
        if (until == ModerationConstants.FOREVER) return -1;

        return (int) Math.clamp((until - System.currentTimeMillis() + 999) / 1000, 0, Integer.MAX_VALUE);
    }
}
