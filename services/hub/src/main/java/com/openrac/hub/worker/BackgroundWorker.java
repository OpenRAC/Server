package com.openrac.hub.worker;

import io.netty.channel.Channel;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.system.constants.WorkerConstants;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * The hub's threads for work that blocks: password hashes and the database. Work answers down
 * the connection that asked, and a failure answers TRY_LATER.
 */

public final class BackgroundWorker {
    private static volatile Executor executor = Executors.newFixedThreadPool(WorkerConstants.ACCOUNT_THREADS, runnable -> {
        Thread thread = new Thread(runnable, "hub-work");

        thread.setDaemon(true);

        return thread;
    });

    private BackgroundWorker() {}

    /**
     * Runs work off the event loops.
     * @param channel The connection that asked, told TRY_LATER if the work fails.
     * @param work The work, which answers on its own.
     */

    public static void run(Channel channel, Runnable work) {
        executor.execute(() -> {
            try {
                work.run();
            } catch (RuntimeException exception) {
                Log.error("Request connection=" + channel.id().asShortText() + " failed: " + exception.getClass().getSimpleName() + ".");
                channel.writeAndFlush(new ErrorPacket(Opcodes.Error.TRY_LATER));
            }
        });
    }

    /**
     * Runs upkeep nobody waits for, logging a failure.
     * @param what What the work does, for the log.
     * @param work The work.
     */

    public static void run(String what, Runnable work) {
        executor.execute(() -> {
            try {
                work.run();
            } catch (RuntimeException exception) {
                Log.error("Could not " + what + ": " + exception.getClass().getSimpleName() + ".");
            }
        });
    }

    /**
     * @param executor What runs the work from now on; tests run it inline.
     */

    public static void setExecutor(Executor executor) {
        BackgroundWorker.executor = executor;
    }
}
