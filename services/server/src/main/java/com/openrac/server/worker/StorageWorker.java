package com.openrac.server.worker;

import com.openrac.common.utils.logger.Log;
import com.openrac.server.database.ModSetStore;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.system.constants.ModSetConstants;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Writes files now and then, which must not hold up an event loop: the flags the server raised
 * against players, and the launcher's mod sets.
 */

public final class StorageWorker implements AutoCloseable {
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("mod-set-saver").daemon().factory());

    private final Path modSetFile = Path.of(ModSetConstants.MODSET_FILE);

    private ModSetStore modSets; // Null while the HTTP port is closed.

    /**
     * Stops the schedule and saves everything once more.
     */

    @Override
    public void close() {
        // Without the HTTP port there is nothing new to save.
        if (modSets != null) saveModSets();

        worker.shutdownNow();
        ServerModeration.local.getTrust().flushFlags();
    }

    /**
     * Starts saving the players' flags.
     */

    public void start() {
        worker.scheduleWithFixedDelay(ServerModeration.local.getTrust()::flushFlags, 1, 1, TimeUnit.SECONDS);
    }

    /**
     * Reads the stored mod sets.
     * @param modSets Where they go.
     */

    public void loadModSets(ModSetStore modSets) {
        try {
            modSets.load(modSetFile);
        } catch (IOException exception) {
            // Codes lost at worst; the launcher then asks for a new one.
            Log.error("Could not read " + modSetFile + ", starting empty: " + exception + ".");
        }
    }

    /**
     * Starts saving the mod sets.
     * @param modSets The sets.
     */

    public void startModSets(ModSetStore modSets) {
        this.modSets = modSets;

        worker.scheduleWithFixedDelay(this::saveModSets, ModSetConstants.MODSET_SAVE_MINUTES, ModSetConstants.MODSET_SAVE_MINUTES, TimeUnit.MINUTES);
    }

    /**
     * Writes the mod sets to their file, so that a restart keeps the codes.
     */

    private void saveModSets() {
        try {
            modSets.save(modSetFile);
        } catch (IOException exception) {
            Log.error("Could not write " + modSetFile + ": " + exception + ".");
        }
    }
}
