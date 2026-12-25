package com.openrac.server.game.maps;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Random;

/**
 * Map files for tests, written by the format's own description.
 */

public final class MapFiles {
    /**
     * Writes a file with blocks of the given sizes.
     * @param base The base map.
     * @param name The map's name.
     * @param maker The maker's name.
     * @param tags The blocks, four letters each.
     * @param sizes The blocks' sizes.
     * @return The file.
     */

    public static byte[] create(int base, String name, String maker, String[] tags, int... sizes) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        int start = 96 + 16 * tags.length;
        ByteBuffer table = ByteBuffer.allocate(16 * tags.length).order(ByteOrder.LITTLE_ENDIAN);

        for (int i = 0; i < tags.length; i++) {
            while (body.size() % 16 != 0) body.write(0);

            byte[] block = new byte[sizes[i]];

            // The same name gives the same file, another name another one.
            new Random(name.hashCode() + i).nextBytes(block);
            table.put(tags[i].getBytes(StandardCharsets.US_ASCII)).putInt(start + body.size()).putInt(block.length).putInt(0);
            body.writeBytes(block);
        }

        ByteBuffer file = ByteBuffer.allocate(start + body.size()).order(ByteOrder.LITTLE_ENDIAN);

        file.put("ORACMAP1".getBytes(StandardCharsets.US_ASCII)).putInt(file.capacity()).putShort((short) base);
        file.put(16, name.getBytes(StandardCharsets.ISO_8859_1)).put(48, maker.getBytes(StandardCharsets.ISO_8859_1));
        file.putInt(80, tags.length).put(96, table.array()).put(start, body.toByteArray());

        return file.array();
    }

    /**
     * @param base The base map.
     * @param name The map's name.
     * @param size The size of its one block.
     * @return The file.
     */

    public static byte[] create(int base, String name, int size) {
        return create(base, name, "Tester", new String[] {"OBJS"}, size);
    }

    /**
     * @param number The number the server gives it.
     * @param base The base map.
     * @param name The map's name.
     * @param size The size of its one block.
     * @return The map, as the folder would offer it.
     */

    public static CustomMap createMap(int number, int base, String name, int size) {
        byte[] content = create(base, name, size);

        return new CustomMap(number, digest(content), new MapHeader(base, name, "Tester"), content);
    }

    /**
     * @param content A file.
     * @return Its SHA-256.
     */

    public static byte[] digest(byte[] content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
