package com.openrac.server.game.maps;

import com.openrac.common.system.constants.CustomMapConstants;
import com.openrac.server.system.constants.MapFileConstants;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/**
 * What a map file says of itself, once its header and its table of blocks are checked. The blocks'
 * contents are for the game, which checks every number in them.
 * @param base The disc's map it stands on.
 * @param name Its name, plain ASCII.
 * @param maker Its maker's name, plain ASCII, or empty.
 */

public record MapHeader(int base, String name, String maker) {
    /**
     * Checks a file and reads its header.
     * @param content The whole file.
     * @return The header.
     * @throws InvalidMapException If the file breaks a rule of the format.
     */

    public static MapHeader read(byte[] content) throws InvalidMapException {
        // The header and one block row are the least there is.
        if (content.length < MapFileConstants.TABLE_OFFSET + MapFileConstants.BLOCK_ROW_BYTES || !startsWithMagic(content))
            throw new InvalidMapException("it is not a multiplayer map of OpenRAC");

        ByteBuffer file = ByteBuffer.wrap(content).order(ByteOrder.LITTLE_ENDIAN);

        // An unfinished copy is the usual reason.
        if (file.getInt(MapFileConstants.SIZE_OFFSET) != content.length) throw new InvalidMapException("it is not complete, copy it again");

        int base = Short.toUnsignedInt(file.getShort(MapFileConstants.BASE_OFFSET));

        // Only the ten online maps can carry a custom one.
        if (base < CustomMapConstants.FIRST_BASE || base > CustomMapConstants.LAST_BASE) throw new InvalidMapException("it stands on a map that is not an online map");

        requireZeros(content, MapFileConstants.BASE_PADDING_OFFSET, MapFileConstants.NAME_OFFSET);
        requireZeros(content, MapFileConstants.COUNT_PADDING_OFFSET, MapFileConstants.TABLE_OFFSET);

        String name = readName(content, MapFileConstants.NAME_OFFSET, MapFileConstants.MAX_NAME_LENGTH);
        String maker = readName(content, MapFileConstants.MAKER_OFFSET, MapFileConstants.MAX_MAKER_LENGTH);

        // Players pick a map by its name.
        if (name.isEmpty()) throw new InvalidMapException("the map has no name");

        checkBlocks(file, content);

        return new MapHeader(base, name, maker);
    }

    /**
     * @param content A file at least as long as the header.
     * @return Whether it starts like a map.
     */

    private static boolean startsWithMagic(byte[] content) {
        return new String(content, 0, MapFileConstants.MAGIC.length(), StandardCharsets.ISO_8859_1).equals(MapFileConstants.MAGIC);
    }

    /**
     * Reads a text field, whose rest must be zeros. Other players see it on their screens.
     * @param content The file.
     * @param offset Where the field starts.
     * @param limit The most characters it may hold.
     * @return The text.
     * @throws InvalidMapException If it is not plain text of that length.
     */

    private static String readName(byte[] content, int offset, int limit) throws InvalidMapException {
        int length = 0;

        while (length < MapFileConstants.NAME_FIELD_BYTES && content[offset + length] != 0) length++;

        String text = new String(content, offset, length, StandardCharsets.ISO_8859_1);

        // The game draws these characters and no others.
        if (length > limit || !text.strip().equals(text) || !text.chars().allMatch(character -> character >= ' ' && character <= '~'))
            throw new InvalidMapException("its name or its maker's name is not valid");

        requireZeros(content, offset + length, offset + MapFileConstants.NAME_FIELD_BYTES);

        return text;
    }

    /**
     * Checks that the blocks fill the file one after another, each known and there once.
     * @param file The file.
     * @param content The file's bytes.
     * @throws InvalidMapException If they do not.
     */

    private static void checkBlocks(ByteBuffer file, byte[] content) throws InvalidMapException {
        int count = file.getInt(MapFileConstants.COUNT_OFFSET);

        // A count past the limit could also reach past the file.
        if (count < 1 || count > MapFileConstants.MAX_BLOCKS || MapFileConstants.TABLE_OFFSET + count * MapFileConstants.BLOCK_ROW_BYTES > content.length)
            throw new InvalidMapException("its table of contents is damaged");

        Set<String> tags = new HashSet<>();
        long end = MapFileConstants.TABLE_OFFSET + (long) count * MapFileConstants.BLOCK_ROW_BYTES;

        for (int i = 0; i < count; i++) {
            int row = MapFileConstants.TABLE_OFFSET + i * MapFileConstants.BLOCK_ROW_BYTES;
            String tag = new String(content, row, MapFileConstants.TAG_BYTES, StandardCharsets.ISO_8859_1);

            // A newer editor may write blocks this server cannot judge.
            if (!MapFileConstants.CONTENT_TAGS.contains(tag) && !MapFileConstants.PICTURE_TAGS.contains(tag))
                throw new InvalidMapException("it needs a newer version of this server");

            long offset = Integer.toUnsignedLong(file.getInt(row + MapFileConstants.BLOCK_OFFSET_FIELD));
            long size = Integer.toUnsignedLong(file.getInt(row + MapFileConstants.BLOCK_SIZE_FIELD));
            long start = (end + MapFileConstants.BLOCK_ALIGNMENT - 1) / MapFileConstants.BLOCK_ALIGNMENT * MapFileConstants.BLOCK_ALIGNMENT;

            // Nothing may hide between blocks, overlap or leave the file.
            if (!tags.add(tag) || offset != start || size == 0 || offset + size > content.length || file.getInt(row + MapFileConstants.BLOCK_ZERO_FIELD) != 0)
                throw new InvalidMapException("its table of contents is damaged");

            requireZeros(content, (int) end, (int) start);
            end = offset + size;
        }

        // Bytes after the last block belong to nothing.
        if (end != content.length) throw new InvalidMapException("its table of contents is damaged");

        // Pictures alone change nothing on the map.
        if (tags.stream().noneMatch(MapFileConstants.CONTENT_TAGS::contains)) throw new InvalidMapException("it changes nothing on the map");
    }

    /**
     * @param content The file.
     * @param from The first byte that must be zero.
     * @param to The end of these bytes.
     * @throws InvalidMapException If one is not zero.
     */

    private static void requireZeros(byte[] content, int from, int to) throws InvalidMapException {
        // The format keeps these bytes for later.
        for (int i = from; i < to; i++) if (content[i] != 0) throw new InvalidMapException("it has data where the format allows none");
    }
}
