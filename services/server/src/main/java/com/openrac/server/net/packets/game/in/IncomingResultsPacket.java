package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.match.ResultOutbox;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.system.constants.MatchConstants;

/**
 * RESULTS: a host's report on its running match, or a player's receipt for a signed result.
 */

public final class IncomingResultsPacket extends IncomingPacket {
    /**
     * Creates the packet, limited like the hub's statistics are.
     */

    public IncomingResultsPacket() {
        super(true, Connection::getStatsLimit);
    }

    /**
     * Reads the opcode and runs it. Reports and receipts only count for the sender's own party
     * and account.
     * @param connection The connection that sent it.
     * @param payload The packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();

        // Clients that never asked for results have nothing to say about them.
        if (!session.getClient().hasExtension(CapabilityConstants.EXT_RESULTS) || payload.size() == 0) {
            connection.strike("RESULTS");
            return;
        }

        Opcodes.Results opcode = Opcodes.Results.get(payload.readUnsignedByte());

        boolean accepted = switch (opcode) {
            case ACK -> handleReceipt(session, payload);
            case CHECKPOINT, FINAL -> handleReport(session, opcode == Opcodes.Results.FINAL, payload);
            case null, default -> false;
        };

        // Routine when a match ended meanwhile, so it costs no strike.
        if (!accepted) logDrop(session, opcode);
    }

    /**
     * Reads a receipt: what became of the copy, and its signature.
     * @param session The player.
     * @param payload The rest of the packet.
     * @return Whether it could be about one of the player's results.
     */

    private static boolean handleReceipt(Session session, InputBuffer payload) {
        ResultOutbox outbox = ResultOutbox.getCurrent();

        // Guests are never sent anything to confirm later.
        if (outbox == null || session.getAccountId() <= 0 || payload.size() != 1 + MatchConstants.SIGNATURE_BYTES) return false;

        outbox.acknowledge(session.getAccountId(), session.getChannel(), payload.readUnsignedByte(), payload.readRemainingBytes());
        return true;
    }

    /**
     * Passes a host's report to its party.
     * @param session The player.
     * @param terminal Whether it claims to be the match's end.
     * @param payload The rest of the packet.
     * @return Whether the party's match accepted it.
     */

    private static boolean handleReport(Session session, boolean terminal, InputBuffer payload) {
        Party party = session.getParty();

        return party != null && party.getMatch().observe(session, terminal, payload.buffer());
    }

    /**
     * Logs a packet that was ignored.
     * @param session The player.
     * @param opcode What it sent, or null for an unknown opcode.
     */

    private static void logDrop(Session session, Opcodes.Results opcode) {
        Party party = session.getParty();

        Log.debug("Result drop session=" + session.getId() + " client=" + (party == null ? -1 : party.getSlot(session)) + " op=" + opcode + ".");
    }
}
