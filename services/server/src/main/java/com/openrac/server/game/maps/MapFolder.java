package com.openrac.server.game.maps;

import com.openrac.common.system.constants.CustomMapConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.system.constants.MapConstants;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The folder the owner puts map files into. Each look compares it with the last one: new files are
 * checked and taken, others skipped with a reason. It only ever reads. One thread uses it.
 */

public final class MapFolder {
    private final Path directory;
    private final int maxFileBytes;
    private final long maxTotalBytes;
    private final MapNumbers numbers;

    private final Map<String, MapFile> files = new TreeMap<>(); // By name, so the same files win each time.
    private boolean unreadable; // Whether the last look failed, which is logged once.

    /**
     * @param directory The folder. It may be missing.
     * @param maxFileBytes The largest file it takes.
     * @param maxTotalBytes What all maps together may take in memory.
     * @param numbers The numbers of all maps of this server.
     */

    public MapFolder(Path directory, int maxFileBytes, long maxTotalBytes, MapNumbers numbers) {
        this.directory = directory;
        this.maxFileBytes = maxFileBytes;
        this.maxTotalBytes = maxTotalBytes;
        this.numbers = numbers;
    }

    /**
     * Looks at the folder once.
     * @param used Other maps in memory: those rooms play now and those of openrac.dev/mods.
     */

    public void scan(Collection<CustomMap> used) {
        Map<String, BasicFileAttributes> found = list();

        // A folder that cannot be read says nothing about its maps.
        if (found == null) return;

        for (String name : List.copyOf(files.keySet())) if (!found.containsKey(name)) remove(name);

        found.forEach((name, attributes) -> {
            MapFile file = files.computeIfAbsent(name, key -> new MapFile(directory.resolve(key)));

            // Only a file that stood still between two looks is whole.
            if (file.look(attributes) && !file.isSettled()) load(file, used);
        });
    }

    /**
     * Lists the map files, without links and folders.
     * @return Each file's name and attributes, or null when the folder cannot be read.
     */

    private Map<String, BasicFileAttributes> list() {
        Map<String, BasicFileAttributes> found = new TreeMap<>();

        // Most servers have none.
        if (!Files.isDirectory(directory)) return found;

        try (DirectoryStream<Path> paths = Files.newDirectoryStream(directory, path -> path.getFileName().toString().endsWith(MapConstants.FILE_EXTENSION))) {
            for (Path path : paths) {
                BasicFileAttributes attributes = readAttributes(path);

                // A link could lead to any file of this machine.
                if (attributes != null && attributes.isRegularFile()) found.put(path.getFileName().toString(), attributes);
            }
        } catch (IOException | DirectoryIteratorException exception) {
            logUnreadable("cannot be read: " + exception.getClass().getSimpleName());
            return null;
        }

        unreadable = false;

        return found;
    }

    /**
     * @param path A file.
     * @return Its attributes, never those of a link's target, or null when it has just gone.
     */

    private static BasicFileAttributes readAttributes(Path path) {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException exception) {
            return null;
        }
    }

    /**
     * Says once what is wrong with the folder.
     * @param problem What is wrong.
     */

    private void logUnreadable(String problem) {
        // Every look finds the same.
        if (!unreadable) Log.warning("The maps folder " + directory.toAbsolutePath() + " " + problem + ".");

        unreadable = true;
    }

    /**
     * Forgets a file that left the folder.
     * @param name Its name.
     */

    private void remove(String name) {
        MapFile file = files.remove(name);
        CustomMap map = file.getMap();

        // A file that was skipped changes nothing.
        if (map == null) return;

        // Another file can hold the same map.
        Log.notice(file.getLabel() + " is gone" + (holds(map) ? "." : ", map " + map.getLabel() + " is no longer offered."));
    }

    /**
     * Checks a file and takes it, or says why not.
     * @param file The file.
     * @param used The maps rooms play now.
     */

    private void load(MapFile file, Collection<CustomMap> used) {
        // The game would refuse it, so it is not even read.
        if (file.getSize() > maxFileBytes) {
            skip(file, "it has " + format(file.getSize()) + ", and the most is " + format(maxFileBytes), true);
            return;
        }

        List<CustomMap> others = files.values().stream().filter(other -> other != file && other.getMap() != null).map(MapFile::getMap).distinct().toList();

        // One offer holds this many.
        if (others.size() >= CustomMapConstants.MAX_OFFERED) {
            skip(file, "the server has " + CustomMapConstants.MAX_OFFERED + " maps already", false);
            return;
        }

        List<CustomMap> kept = new ArrayList<>(others);

        kept.addAll(used);

        // Maps must never starve the games of memory.
        if (kept.stream().distinct().mapToLong(CustomMap::getSize).sum() + file.getSize() > maxTotalBytes) {
            skip(file, "all maps together would need more than the " + format(maxTotalBytes) + " of memory they may take", false);
            return;
        }

        try {
            byte[] content = file.read();

            // It changed while it was read, so the next looks decide.
            if (content != null) take(file, content, kept);
        } catch (InvalidMapException invalid) {
            skip(file, invalid.getMessage(), true);
        } catch (IOException exception) {
            skip(file, "it cannot be read (" + exception.getClass().getSimpleName() + ")", false);
        }
    }

    /**
     * Offers a file's map.
     * @param file The file.
     * @param content Its bytes.
     * @param kept The maps in memory already.
     * @throws InvalidMapException If it is no map this server can offer.
     */

    private void take(MapFile file, byte[] content, List<CustomMap> kept) throws InvalidMapException {
        MapHeader header = MapHeader.read(content);
        byte[] digest = digest(content);
        CustomMap known = CustomMap.find(kept, digest);

        // Two copies of one file are one map.
        if (known != null && holds(known, file)) {
            file.accept(known);
            Log.notice("Skipped " + file.getLabel() + ": another file holds the same map " + known.getLabel() + ".");
            return;
        }

        // A room may still play this very map.
        file.accept(known == null ? new CustomMap(numbers.get(digest), digest, header, content) : known);
        Log.notice("Took " + file.getLabel() + ": map " + file.getMap().getLabel() + " is offered (" + format(content.length) + ").");
    }

    /**
     * Leaves a file out and says why, once.
     * @param file The file.
     * @param reason Why.
     * @param settled Whether only a new version of the file can change that.
     */

    private static void skip(MapFile file, String reason, boolean settled) {
        String old = file.getMap() == null ? "" : " Its old map " + file.getMap().getLabel() + " is no longer offered.";

        // Every look finds the same reason again.
        if (file.refuse(reason, settled)) Log.warning("Skipped " + file.getLabel() + ": " + reason + "." + old);
    }

    /**
     * @param content A file.
     * @return Its SHA-256.
     */

    private static byte[] digest(byte[] content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * @param bytes A size.
     * @return It as people read it.
     */

    private static String format(long bytes) {
        return bytes < MapConstants.BYTES_PER_MEGABYTE ? Math.max(1, bytes / 1000) + " KB" : String.format(Locale.ROOT, "%.1f MB", bytes / (double) MapConstants.BYTES_PER_MEGABYTE);
    }

    /**
     * @param map A map.
     * @return Whether a file here is offered as it.
     */

    private boolean holds(CustomMap map) {
        return holds(map, null);
    }

    /**
     * @param map A map.
     * @param except A file that does not count, or null.
     * @return Whether another file here is offered as it.
     */

    private boolean holds(CustomMap map, MapFile except) {
        return files.values().stream().anyMatch(file -> file != except && file.getMap() == map);
    }

    /**
     * @return The maps to offer, by name, each once.
     */

    public List<CustomMap> getMaps() {
        return files.values().stream().map(MapFile::getMap).filter(map -> map != null).distinct().sorted(CustomMap.BY_NAME).toList();
    }
}
