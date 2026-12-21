package com.openrac.hub.net.packets.in;

import com.openrac.hub.Background;
import com.openrac.hub.accounts.Account;
import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.indexer.Ingest;
import com.openrac.hub.net.Connection;
import com.openrac.hub.net.packets.model.IncomingPacket;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.utils.logger.Log;

/** Receipts identify the exact envelope by its signature, even for a UUID collision. */
public final class IncomingResultsPacket extends IncomingPacket {
    /** Restricts uploads to known connections. */

    public IncomingResultsPacket() {
        super(true);
    }

    /**
     * Queues a signed upload and returns its exact receipt.
     * @param connection Uploader connection.
     * @param payload Signed result packet.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Account account = AccountController.getAccount(connection.getChannel());
        Ingest index = Ingest.current();
        if (index == null || connection.getServer() == null && account == null || payload.size() <= 65
                || payload.size() > Opcodes.RESULT_LIMIT + 1 || payload.readUnsignedByte() != Opcodes.Results.SIGNED_RESULT.ordinal()) {
            connection.reject("sent invalid result");
            return;
        }
        byte[] bytes = payload.readRemainingBytes();
        long uploader = account == null ? 0 : account.id();
        Background.run("index result", () -> {
            Opcodes.Receipt status = index.accept(bytes, uploader, System.currentTimeMillis());
            OutgoingPacket ack = new OutgoingPacket(Packets.RESULTS.ordinal(), Opcodes.Results.ACK.ordinal());
            ack.writeUnsignedByte(status.ordinal());
            ack.write(bytes, bytes.length - 64, 64);
            connection.getChannel().writeAndFlush(ack);
            Log.debug("Result ingest status=" + status + " uploader=" + uploader + ".");
        });
    }
}
