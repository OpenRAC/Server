package com.openrac.server.game.maps;

import com.openrac.common.net.packets.model.OutputBuffer;

import java.security.MessageDigest;
import java.util.Collection;
import java.util.Comparator;

/**
 * A map file the server can hand out, whole in memory so that no event loop waits for a disk.
 * @param number What this server calls it while it runs, from 1 up.
 * @param digest The file's SHA-256.
 * @param header What the file says of itself.
 * @param content The file, which nobody may change.
 */

public record CustomMap(int number, byte[] digest, MapHeader header, byte[] content) {
    public static final Comparator<CustomMap> BY_NAME = Comparator.comparing((CustomMap map) -> map.header().name(), String.CASE_INSENSITIVE_ORDER)
            .thenComparingInt(CustomMap::number);

    /**
     * @param maps Some maps.
     * @param number A map's number.
     * @return The map with that number, or null.
     */

    public static CustomMap find(Collection<CustomMap> maps, int number) {
        return maps.stream().filter(map -> map.number == number).findFirst().orElse(null);
    }

    /**
     * @param maps Some maps.
     * @param digest A file's SHA-256.
     * @return The map in that file, or null.
     */

    public static CustomMap find(Collection<CustomMap> maps, byte[] digest) {
        return maps.stream().filter(map -> MessageDigest.isEqual(map.digest, digest)).findFirst().orElse(null);
    }

    /**
     * @return The file's size in bytes.
     */

    public int getSize() {
        return content.length;
    }

    /**
     * @return The map as log lines name it.
     */

    public String getLabel() {
        return "\"" + header.name() + "\"" + (header.maker().isEmpty() ? "" : " by " + header.maker());
    }

    /**
     * Writes the map as an OFFER lists it.
     * @return The number, the SHA-256, the size, the base map, the name and the maker.
     */

    public OutputBuffer serialize() {
        OutputBuffer buffer = new OutputBuffer();

        buffer.writeShort((short) number);
        buffer.writeBytes(digest);
        buffer.writeInt(content.length);
        buffer.writeUnsignedByte(header.base());
        buffer.writeString(header.name());
        buffer.writeString(header.maker());

        return buffer;
    }
}
