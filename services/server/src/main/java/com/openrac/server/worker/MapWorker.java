package com.openrac.server.worker;

import com.openrac.common.system.constants.CustomMapConstants;
import com.openrac.common.utils.auth.MinisignKey;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.MapController;
import com.openrac.server.game.maps.CustomMap;
import com.openrac.server.game.maps.MapFolder;
import com.openrac.server.game.maps.MapNumbers;
import com.openrac.server.game.maps.MapSite;
import com.openrac.server.game.maps.SiteFetcher;
import com.openrac.server.system.constants.MapConstants;

import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Keeps the maps on offer up to date without a restart: those of openrac.dev/mods, which come by
 * themselves, and those of the owner's own folder. Each source has a thread of its own, so neither
 * an event loop nor the folder ever waits for the network.
 */

public final class MapWorker implements AutoCloseable {
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("map-folder").daemon().factory());
    private final ScheduledExecutorService siteWorker = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("map-site").daemon().factory());

    private final Path directory;
    private final MapFolder folder;
    private final MapSite site;
    private int looks; // Only counted until the first maps are in.

    /**
     * Creates the worker of a server.
     */

    public MapWorker() {
        this(Path.of(MapConstants.MAPS_DIRECTORY), new SiteFetcher(), MapConstants.SITE_KEY);
    }

    /**
     * @param directory The folder. It may be missing.
     * @param fetcher Downloads from the site.
     * @param key The minisign key of the site's list.
     */

    public MapWorker(Path directory, SiteFetcher fetcher, String key) {
        MapNumbers numbers = new MapNumbers();

        this.directory = directory;
        this.folder = new MapFolder(directory, MapConstants.MAP_MAX_BYTES, MapConstants.MAX_TOTAL_BYTES, numbers);

        try {
            this.site = new MapSite(fetcher, MinisignKey.read(key), numbers, MapConstants.MAX_SITE_BYTES);
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * Stops looking.
     */

    @Override
    public void close() {
        worker.shutdownNow();
        siteWorker.shutdownNow();
        site.close();
    }

    /**
     * Starts looking, if the owner turned custom maps on.
     * @param enabled Whether the option is on.
     */

    public void start(boolean enabled) {
        // Without the option the folder is not even opened.
        if (!enabled) {
            Log.notice("Custom maps are off. CUSTOM_MAPS=true turns them on.");
            return;
        }

        // Players who come before the first look get an empty offer.
        MapController.publish(List.of());
        worker.scheduleWithFixedDelay(this::look, 0, MapConstants.SCAN_SECONDS, TimeUnit.SECONDS);

        // The next look after a refresh offers what it brought.
        siteWorker.scheduleWithFixedDelay(this::refresh, 0, MapConstants.SITE_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * Brings the maps of the site up to date.
     */

    public void refresh() {
        try {
            List<CustomMap> known = new ArrayList<>(MapController.getUsed());

            known.addAll(MapController.getOffered());
            site.refresh(known);
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException | OutOfMemoryError failure) {
            // An error would end the schedule, and with it every later refresh.
            Log.error("Could not read the maps of openrac.dev/mods: " + failure + ".");
        }
    }

    /**
     * Puts both sources into one list. The owner's own files go first when there are too many.
     * @param own The maps of the folder.
     * @param others The maps of the site.
     * @return The maps to offer, by name.
     */

    private static List<CustomMap> merge(List<CustomMap> own, List<CustomMap> others) {
        return Stream.concat(own.stream(), others.stream().filter(map -> CustomMap.find(own, map.digest()) == null))
                .limit(CustomMapConstants.MAX_OFFERED).sorted(CustomMap.BY_NAME).toList();
    }

    /**
     * Looks once and publishes what is there.
     */

    public void look() {
        try {
            List<CustomMap> others = site.getMaps();
            List<CustomMap> known = new ArrayList<>(MapController.getUsed());

            known.addAll(others);
            folder.scan(known);
            MapController.publish(merge(folder.getMaps(), others));
        } catch (RuntimeException | OutOfMemoryError failure) {
            // An error would end the schedule, and with it every later look.
            Log.error("Could not look into the maps folder: " + failure + ".");
        }

        // Files are taken at the second look at the earliest.
        if (looks < MapConstants.START_LOOKS && ++looks == MapConstants.START_LOOKS)
            Log.notice("Custom maps are on: those of openrac.dev/mods come by themselves, and " + folder.getMaps().size() + " in " + directory.toAbsolutePath() + ".");
    }
}
