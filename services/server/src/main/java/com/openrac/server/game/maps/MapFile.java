package com.openrac.server.game.maps;

import com.openrac.server.system.constants.MapConstants;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Set;

/**
 * One file of the maps folder, as the last look saw it. Only the folder's own thread uses it.
 */

final class MapFile {
    private final Path path;

    private long size = -1; // Unlike any file's, so the first look is a change.
    private FileTime modified;

    private boolean settled; // Whether this version was judged for good.
    private String refusal = ""; // Why it is not offered, as last logged.
    private CustomMap map; // Null while the file is not offered.

    /**
     * @param path Where the file is.
     */

    MapFile(Path path) {
        this.path = path;
    }

    /**
     * Looks at the file's size and time. A file that is still being copied changes between looks.
     * @param attributes What the file system says now.
     * @return Whether nothing changed since the last look.
     */

    boolean look(BasicFileAttributes attributes) {
        // The same as last time.
        if (attributes.size() == size && attributes.lastModifiedTime().equals(modified)) return true;

        size = attributes.size();
        modified = attributes.lastModifiedTime();
        settled = false;
        refusal = "";

        return false;
    }

    /**
     * Reads the whole file, never through a link.
     * @return Its bytes, or null when it changed meanwhile.
     * @throws IOException If it cannot be read.
     */

    byte[] read() throws IOException {
        ByteBuffer content = ByteBuffer.allocate((int) size);

        try (SeekableByteChannel channel = Files.newByteChannel(path, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
            while (content.hasRemaining() && channel.read(content) >= 0);
        }

        BasicFileAttributes now = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);

        // The next looks see whether it has settled again.
        return !content.hasRemaining() && now.isRegularFile() && look(now) ? content.array() : null;
    }

    /**
     * Takes the map this version of the file holds.
     * @param map The map.
     */

    void accept(CustomMap map) {
        this.map = map;
        settled = true;
        refusal = "";
    }

    /**
     * Leaves the file out.
     * @param reason Why.
     * @param settled Whether only a new version of the file can change that.
     * @return Whether the reason is new and worth a line in the log.
     */

    boolean refuse(String reason, boolean settled) {
        boolean changed = !reason.equals(refusal);

        this.settled = settled;
        map = null;
        refusal = reason;

        return changed;
    }

    /**
     * @return Whether this version was judged for good.
     */

    boolean isSettled() {
        return settled;
    }

    /**
     * @return The file's size in bytes.
     */

    long getSize() {
        return size;
    }

    /**
     * @return The map it is offered as, or null.
     */

    CustomMap getMap() {
        return map;
    }

    /**
     * @return Its name for the log, short and without anything that could forge a line.
     */

    String getLabel() {
        String name = path.getFileName().toString().replaceAll("[^ -~]", "?");

        return name.length() > MapConstants.MAX_LOGGED_NAME ? name.substring(0, MapConstants.MAX_LOGGED_NAME) + "..." : name;
    }
}
