package com.openrac.server.worker;

import com.openrac.common.utils.Clock;
import com.openrac.server.controllers.SweepController;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Gives up on what waited too long in the parties: seats held for a resume, loads and idle players.
 * It runs once a second, off the event loops.
 */

public final class PartyWorker implements AutoCloseable {
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("party-sweeper").daemon().factory());

    /**
     * Stops sweeping.
     */

    @Override
    public void close() {
        worker.shutdownNow();
    }

    /**
     * Starts sweeping.
     */

    public void start() {
        worker.scheduleWithFixedDelay(() -> SweepController.sweep(Clock.now()), 1, 1, TimeUnit.SECONDS);
    }

}
