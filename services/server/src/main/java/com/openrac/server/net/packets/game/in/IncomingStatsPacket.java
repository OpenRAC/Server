package com.openrac.server.net.packets.game.in;

import io.netty.channel.Channel;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.system.constants.StatsConstants;
import com.openrac.hub.controllers.StatsController;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.system.constants.MatchConstants;

/**
 * STATS: reads of this server's own ranking, which it works out from its signed results. A client
 * has no authority to write it.
 */

public final class IncomingStatsPacket extends IncomingPacket {
    /**
     * Creates the packet, limited like the hub's statistics are.
     */

    public IncomingStatsPacket() {
        super(true, Connection::getStatsLimit);
    }

    /**
     * Reads the opcode and the game family, and answers the request.
     * @param connection The connection that sent it.
     * @param payload The packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Channel channel = connection.getChannel();
        Opcodes.Stats opcode = Opcodes.Stats.get(payload.readUnsignedByte());
        String family = payload.readString();

        // Only a player with a verified key was given this ranking.
        boolean known = StatsController.getRanking(channel, family) != null && opcode != null;

        boolean valid = known && switch (opcode) {
            case LADDER_READ -> readLadder(channel, family, payload);
            case LADDER_PAGE -> readPage(channel, family, payload);
            case LADDER_POSITION -> readPosition(channel, family, payload);
            default -> false;
        };

        // A wrong request counts against the connection.
        if (!valid) connection.strike("STATS");
    }

    /**
     * Answers with one account's row.
     * @param channel The player's connection.
     * @param family The game family.
     * @param payload The account and the ladder.
     * @return Whether the request had its exact size.
     */

    private static boolean readLadder(Channel channel, String family, InputBuffer payload) {
        // Every request has one size.
        if (payload.size() != MatchConstants.LADDER_READ_BYTES) return false;

        StatsController.sendLadder(channel, family, payload.readLong(), payload.readInt());
        return true;
    }

    /**
     * Answers with a page of a ladder.
     * @param channel The player's connection.
     * @param family The game family.
     * @param payload The ladder, the column, the direction, the first position and the rows.
     * @return Whether the request had its exact size.
     */

    private static boolean readPage(Channel channel, String family, InputBuffer payload) {
        // Every request has one size.
        if (payload.size() != MatchConstants.LADDER_PAGE_BYTES) return false;

        int ladder = payload.readInt();
        int column = payload.readUnsignedByte();
        boolean descending = payload.readUnsignedByte() != 0;
        int start = Math.max(1, payload.readInt());
        int count = Math.min(StatsConstants.MAX_LADDER_PAGE, payload.readUnsignedByte());

        // The game asks for columns its ladders do not have.
        if (column < StatsConstants.MAX_LADDER_STATS) StatsController.sendPage(channel, family, ladder, column, descending, start, count);

        return true;
    }

    /**
     * Answers with an account's position in a ladder.
     * @param channel The player's connection.
     * @param family The game family.
     * @param payload The account, the ladder, the column and the direction.
     * @return Whether the request had its exact size.
     */

    private static boolean readPosition(Channel channel, String family, InputBuffer payload) {
        // Every request has one size.
        if (payload.size() != MatchConstants.LADDER_POSITION_BYTES) return false;

        long account = payload.readLong();
        int ladder = payload.readInt();
        int column = payload.readUnsignedByte();
        boolean descending = payload.readUnsignedByte() != 0;

        // A column past the last gets no answer.
        if (column < StatsConstants.MAX_LADDER_STATS) StatsController.sendPosition(channel, family, account, ladder, column, descending);

        return true;
    }
}
