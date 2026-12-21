package com.openrac.server.results;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;

import com.openrac.hub.Constants;
import com.openrac.hub.stats.StatsController;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.party.Party;
import com.openrac.utils.logger.Log;

/** Only an opted-in console can acknowledge its own copies or report for its current party. */
public final class ResultPackets extends IncomingPacket {
    /** Applies the session statistics budget to match reports. */

    public ResultPackets() {
        super(true, Connection::getStatsLimit);
    }

    /**
     * Processes an acknowledgement or host observation.
     * @param connection Reporting client.
     * @param payload Result packet body.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();
        Party party = session.getParty();
        if ((session.extensions() & Opcodes.EXT_RESULTS) == 0 || payload.size() == 0) {
            connection.strike("RESULTS");
            return;
        }
        Opcodes.Results op = Opcodes.Results.get(payload.readUnsignedByte());
        ResultOutbox service = ResultOutbox.current();
        if (op == Opcodes.Results.ACK && payload.size() == 65 && session.getAccountId() > 0 && service != null) {
            service.receipt(session.getAccountId(), session.getChannel(), payload.readUnsignedByte(), payload.readRemainingBytes());
            return;
        }
        if (party == null || op != Opcodes.Results.CHECKPOINT && op != Opcodes.Results.FINAL
                || !party.observe(session, op == Opcodes.Results.FINAL, payload.buffer()))
            Log.debug("Result drop session=" + session.getId() + " client=" + (party == null ? -1 : party.getSlot(session)) + " op=" + op + ".");
    }

    /** Only negotiated reads reach the local ranking. A direct link has no authority to write it. */
    public static final class LocalStats extends IncomingPacket {
        /** Restricts local ladder reads to active sessions. */

        public LocalStats() {
            super(true, Connection::getStatsLimit);
        }

        /**
         * Serves negotiated read-only ladder operations.
         * @param connection Requesting client.
         * @param payload Statistics request.
         */

        @Override
        public void handle(Connection connection, InputBuffer payload) {
            Channel channel = connection.getChannel();
            Opcodes.Stats op = Opcodes.Stats.get(payload.readUnsignedByte());
            String family = payload.readString();
            if (StatsController.index(channel, family) == null) {
                connection.strike("STATS");
                return;
            }
            if (op == Opcodes.Stats.LADDER_READ && payload.size() == 12)
                StatsController.readLadder(channel, family, payload.readLong(), payload.readInt());
            else if (op == Opcodes.Stats.LADDER_PAGE && payload.size() == 11) {
                int type = payload.readInt(), index = payload.readUnsignedByte();
                boolean descending = payload.readUnsignedByte() != 0;
                int start = Math.max(1, payload.readInt());
                int count = Math.min(Constants.MAX_LADDER_PAGE, payload.readUnsignedByte());
                if (index < Constants.MAX_LADDER_STATS) StatsController.page(channel, family, type, index, descending, start, count);
            } else if (op == Opcodes.Stats.LADDER_POSITION && payload.size() == 14) {
                long account = payload.readLong();
                int type = payload.readInt(), index = payload.readUnsignedByte();
                boolean descending = payload.readUnsignedByte() != 0;
                if (index < Constants.MAX_LADDER_STATS) StatsController.position(channel, family, account, type, index, descending);
            } else connection.strike("STATS");
        }
    }

    /** Receipts on the registered hub connection can retire only the hub destination. */
    public static final class Hub extends com.openrac.net.packets.model.IncomingPacket<ChannelHandlerContext> {
        /** Accepts receipts on the region's outbound hub link. */

        public Hub() {
            super(false);
        }

        /**
         * Matches the hub receipt against pending deliveries.
         * @param context Hub channel context.
         * @param payload Receipt bytes.
         */

        @Override
        public void handle(ChannelHandlerContext context, InputBuffer payload) {
            ResultOutbox service = ResultOutbox.current();
            if (payload.size() == 66 && payload.readUnsignedByte() == Opcodes.Results.ACK.ordinal() && service != null)
                service.receipt(0, context.channel(), payload.readUnsignedByte(), payload.readRemainingBytes());
        }
    }
}
