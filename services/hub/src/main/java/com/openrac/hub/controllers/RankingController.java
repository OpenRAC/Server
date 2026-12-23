package com.openrac.hub.controllers;

import io.netty.channel.Channel;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.values.Receipt;
import com.openrac.common.system.constants.ResultConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.ranking.ResultIndex;
import com.openrac.hub.worker.BackgroundWorker;

/**
 * Runs the hub's own ranking, from the results its operator's servers sign.
 */

public final class RankingController {
    private static volatile ResultIndex index; // Null until the hub starts, and after it stopped.

    private RankingController() {}

    /**
     * Binds the result handlers to the running hub.
     * @param index The active index, or null on shutdown.
     */

    public static void install(ResultIndex index) {
        RankingController.index = index;
    }

    /**
     * Indexes a delivered result and answers with its exact receipt.
     * @param channel The deliverer's connection.
     * @param uploader Its account, or 0 for a registered server.
     * @param envelope The signed bytes. The receipt names them by their signature, even for a UUID collision.
     */

    public static void submit(Channel channel, long uploader, byte[] envelope) {
        ResultIndex active = index;

        BackgroundWorker.run("index result", () -> {
            Receipt status = active.accept(envelope, uploader, System.currentTimeMillis());
            OutgoingPacket receipt = new OutgoingPacket(Packets.RESULTS.ordinal(), Opcodes.Results.ACK.ordinal());

            receipt.writeUnsignedByte(status.ordinal());
            receipt.write(envelope, envelope.length - ResultConstants.SIGNATURE_BYTES, ResultConstants.SIGNATURE_BYTES);
            channel.writeAndFlush(receipt);

            Log.debug("Result ingest status=" + status + " uploader=" + uploader + ".");
        });
    }

    /**
     * Removes the shared results of a deleted player.
     * @param account The account.
     */

    public static void deleteAccount(long account) {
        ResultIndex active = index;

        // Tools and tests run a directory without a ranking.
        if (active != null) active.deleteAccount(account);
    }

    /**
     * @return The active index, or null.
     */

    public static ResultIndex getIndex() {
        return index;
    }

    /**
     * @return Whether this hub ranks signed results.
     */

    public static boolean isActive() {
        return index != null;
    }
}
