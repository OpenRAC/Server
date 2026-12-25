package com.openrac.server.game.maps;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import com.openrac.common.system.constants.CustomMapConstants;
import com.openrac.common.utils.HashUtils;
import com.openrac.common.utils.auth.MinisignKey;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.system.constants.MapConstants;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The maps of openrac.dev/mods. Each refresh reads the signed list and downloads what is new. Only
 * files the list names by their SHA-256 are taken, and they stay in memory: nothing is written to
 * the disk. One thread refreshes; any thread may ask for the maps.
 */

public final class MapSite implements AutoCloseable {
    private final SiteFetcher fetcher;
    private final MinisignKey key;
    private final MapNumbers numbers;
    private final long maxTotalBytes;

    private final Set<String> logged = new HashSet<>(); // Problems of the last refresh, each logged once.
    private volatile List<CustomMap> maps = List.of();
    private long serial; // Of the newest list seen, which never goes back.

    /**
     * @param fetcher Downloads from the site.
     * @param key The key the list is signed with.
     * @param numbers The numbers of all maps of this server.
     * @param maxTotalBytes What these maps together may take in memory.
     */

    public MapSite(SiteFetcher fetcher, MinisignKey key, MapNumbers numbers, long maxTotalBytes) {
        this.fetcher = fetcher;
        this.key = key;
        this.numbers = numbers;
        this.maxTotalBytes = maxTotalBytes;
    }

    /**
     * Drops the open connections.
     */

    @Override
    public void close() {
        fetcher.close();
    }

    /**
     * Brings the maps up to date. When the site cannot be reached, the last maps stay.
     * @param known Other maps in memory, which are not downloaded again.
     * @throws InterruptedException When the server is stopping.
     */

    public void refresh(Collection<CustomMap> known) throws InterruptedException {
        Set<String> problems = new HashSet<>();

        try {
            take(readList(problems), known, problems);
        } catch (IOException | GeneralSecurityException | RuntimeException failure) {
            warn("The map list of openrac.dev could not be read: " + failure.getMessage() + ". The next try is in "
                    + MapConstants.SITE_SECONDS / 60 + " minutes.", problems);
        }

        logged.retainAll(problems);
    }

    /**
     * Downloads the list and checks who signed it.
     * @param problems Collects what is wrong.
     * @return The maps it names, the newest first.
     */

    private List<SiteMap> readList(Set<String> problems) throws IOException, GeneralSecurityException, InterruptedException {
        byte[] content = fetcher.fetch(URI.create(MapConstants.SITE_LIST), MapConstants.MAX_LIST_BYTES);
        String comment = key.verify(content, fetcher.fetch(URI.create(MapConstants.SITE_LIST + ".minisig"), MapConstants.MAX_SIGNATURE_BYTES));
        JsonObject list = JsonParser.parseString(new String(content, StandardCharsets.UTF_8)).getAsJsonObject();
        long number = list.get("serial").getAsLong();

        // The same key signs the lists of mods.
        if (!comment.equals(MapConstants.SITE_COMMENT + number)) throw new SecurityException("it is another list");

        // An old list could bring a map back that was taken down.
        if (number < serial) throw new SecurityException("it is older than the last one");

        // The site makes a new list every hour.
        if (Instant.parse(list.get("expires").getAsString()).isBefore(Instant.now()))
            warn("The map list of openrac.dev is out of date. It is used all the same.", problems);

        List<SiteMap> found = SiteMap.read(list);

        serial = number;

        return found;
    }

    /**
     * Takes the maps of the list, as many as fit.
     * @param found The maps on the site.
     * @param known Other maps in memory.
     * @param problems Collects what is wrong.
     */

    private void take(List<SiteMap> found, Collection<CustomMap> known, Set<String> problems) throws InterruptedException {
        List<CustomMap> before = maps;
        List<CustomMap> loaded = new ArrayList<>(before);
        List<CustomMap> kept = new ArrayList<>();
        long total = 0;

        loaded.addAll(known);

        for (SiteMap map : found) {
            // The newest ones win.
            if (kept.size() == CustomMapConstants.MAX_OFFERED || total + map.size() > maxTotalBytes) {
                warn("openrac.dev/mods has more maps than this server can hold. It offers the newest ones.", problems);
                break;
            }

            CustomMap file = CustomMap.find(loaded, map.digest());

            // New, or not taken last time.
            if (file == null) file = load(map, problems);
            if (file == null || kept.contains(file)) continue;

            kept.add(file);
            total += file.getSize();

            // Players see it within seconds.
            if (!before.contains(file)) Log.notice("Took map " + file.getLabel() + " from openrac.dev/mods.");
        }

        for (CustomMap map : before)
            // Taken down, or replaced by a new version.
            if (!kept.contains(map)) Log.notice("Map " + map.getLabel() + " is no longer on openrac.dev/mods, or has a new version.");

        maps = List.copyOf(kept);
    }

    /**
     * Downloads a map and checks that it is the one the list names.
     * @param map The map.
     * @param problems Collects what is wrong.
     * @return The map, or null when it cannot be taken now.
     */

    private CustomMap load(SiteMap map, Set<String> problems) throws InterruptedException {
        try {
            // The game takes no larger one.
            if (map.size() > MapConstants.MAP_MAX_BYTES) throw new InvalidMapException("it is too large");

            byte[] content = fetcher.fetch(map.address(), map.size());

            // The signature of the list covers this.
            if (!MessageDigest.isEqual(HashUtils.sha256(content), map.digest())) throw new InvalidMapException("the file is not the one in the list");

            return new CustomMap(numbers.get(map.digest()), map.digest(), MapHeader.read(content), content);
        } catch (IOException | InvalidMapException failure) {
            warn("Skipped map " + map.id() + " of openrac.dev/mods: " + failure.getMessage() + ".", problems);
            return null;
        }
    }

    /**
     * Logs a problem, unless the last refresh had it too.
     * @param problem What to say.
     * @param problems Collects it.
     */

    private void warn(String problem, Set<String> problems) {
        problems.add(problem);

        // Every refresh finds the same.
        if (logged.add(problem)) Log.warning(problem);
    }

    /**
     * @return The maps to offer.
     */

    public List<CustomMap> getMaps() {
        return maps;
    }
}
