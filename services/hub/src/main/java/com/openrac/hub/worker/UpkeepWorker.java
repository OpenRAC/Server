package com.openrac.hub.worker;

import com.openrac.common.utils.Clock;
import com.openrac.hub.controllers.AccountController;
import com.openrac.hub.controllers.DirectoryController;
import com.openrac.hub.controllers.ServerController;
import com.openrac.hub.system.constants.AuthConstants;
import com.openrac.hub.system.constants.WorkerConstants;

import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The hub's scheduled jobs: silent servers, mirrored homes, idle website names, expired sessions and
 * the public name archive. It never runs on an event loop's time.
 */

public final class UpkeepWorker {
    private final Path names;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "hub-sweeper");

        thread.setDaemon(true);

        return thread;
    });

    /**
     * @param names Directory for the hub's public name archive.
     */

    public UpkeepWorker(Path names) {
        this.names = names;
    }

    /**
     * Schedules every job. The hub must be loaded.
     */

    public void start() {
        schedule(WorkerConstants.SWEEP_SECONDS, WorkerConstants.SWEEP_SECONDS, () -> ServerController.sweep(Clock.now()));
        schedule(AuthConstants.LOGIN_WINDOW_SECONDS, AuthConstants.LOGIN_WINDOW_SECONDS, AccountController::sweep);

        // These wait for the database or other hubs, never on the timer.
        schedule(WorkerConstants.REPLICATION_DELAY_SECONDS, WorkerConstants.REPLICATION_SECONDS,
                () -> BackgroundWorker.run("replicate homes", DirectoryController.getDirectory()::replicate));
        schedule(WorkerConstants.EXPIRY_DELAY_SECONDS, WorkerConstants.EXPIRY_SECONDS,
                () -> BackgroundWorker.run("expire website names", () -> DirectoryController.getDirectory().expireReservations(Instant.now())));
        schedule(0, WorkerConstants.EXPORT_SECONDS, () -> BackgroundWorker.run("export names", () -> DirectoryController.export(names)));
    }

    /**
     * @param delay Seconds before the first run.
     * @param pause Seconds between the end of a run and the next.
     * @param job The job.
     */

    private void schedule(int delay, int pause, Runnable job) {
        scheduler.scheduleWithFixedDelay(job, delay, pause, TimeUnit.SECONDS);
    }

    /**
     * Ends the schedule. A running background job finishes.
     */

    public void stop() {
        scheduler.shutdownNow();
    }
}
