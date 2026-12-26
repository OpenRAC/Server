package com.openrac.server.game.maps;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;

/**
 * Reads good map files and refuses every way a header or a table of blocks can lie.
 */

@DisplayName("Map Header Tests")
class MapHeaderTests {
    private static final String[] TWO = {"OBJS", "PHOT"};

    /**
     * @return A good file with two blocks, the first of 20 bytes, so 12 zeros follow it.
     */

    private static byte[] create() {
        return MapFiles.create(41, "Neon Docks", "Clank", TWO, 20, 40);
    }

    /**
     * Expects a refusal.
     * @param content The file.
     */

    private static void assertRefused(byte[] content) {
        InvalidMapException refusal = Assertions.assertThrows(InvalidMapException.class, () -> MapHeader.read(content));

        // The reason ends up in the owner's log as it is.
        Assertions.assertFalse(refusal.getMessage().isBlank());
    }

    /**
     * Changes a good file at one place.
     * @param offset Where.
     * @param value The bytes there.
     * @return The file.
     */

    private static byte[] patch(int offset, byte... value) {
        byte[] content = create();

        System.arraycopy(value, 0, content, offset, value.length);

        return content;
    }

    /**
     * Changes one number of a good file.
     * @param offset Where.
     * @param value The number.
     * @return The file.
     */

    private static byte[] patchInt(int offset, int value) {
        return patch(offset, ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array());
    }

    @Test
    @DisplayName("A good file gives its base map and its names")
    void testGoodFile() throws InvalidMapException {
        Assertions.assertEquals(new MapHeader(41, "Neon Docks", "Clank"), MapHeader.read(create()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"OBJS", "BORW", "AREA", "SPWN", "SETT", "COLL", "TERR", "TIES", "SHRB"})
    @DisplayName("Every block of the format alone makes a map")
    void testContentBlocks(String tag) throws InvalidMapException {
        Assertions.assertEquals("", MapHeader.read(MapFiles.create(49, "A", "", new String[] {tag}, 1)).maker());
    }

    @ParameterizedTest
    @CsvSource({"PHOT", "PLAN", "EVIL", "objs"})
    @DisplayName("Pictures alone and unknown blocks make none")
    void testUselessBlocks(String tag) {
        assertRefused(MapFiles.create(41, "A", "", new String[] {tag}, 16));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 39, 50, 65_535})
    @DisplayName("Only the ten online maps can be the base")
    void testBase(int base) {
        assertRefused(MapFiles.create(base, "A", "", TWO, 16, 16));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " A", "A ", "A\nB", "A\u007f", "\u00e4", "123456789012345678901", "1234567890123456789012345678901"})
    @DisplayName("Names other players could not read are refused")
    void testName(String name) {
        assertRefused(MapFiles.create(41, name, "", TWO, 16, 16));
    }

    @Test
    @DisplayName("Names may fill their fields but not pass them")
    void testNameLimits() throws InvalidMapException {
        Assertions.assertEquals(20, MapHeader.read(MapFiles.create(41, "x".repeat(20), "y".repeat(31), TWO, 16, 16)).name().length());
        assertRefused(MapFiles.create(41, "A", "y".repeat(32), TWO, 16, 16));
        // Something behind the name's end.
        assertRefused(patch(16 + 31, (byte) 'x'));
        assertRefused(patch(48, (byte) '\r'));
    }

    @Test
    @DisplayName("Bytes the format keeps must be zero, between blocks too")
    void testZeros() {
        for (int offset : new int[] {14, 15, 84, 95, 96 + 12, 112 + 15, 128 + 20, 128 + 31}) assertRefused(patch(offset, (byte) 1));
    }

    @Test
    @DisplayName("Sizes and offsets that lie are refused")
    void testLyingNumbers() {
        int size = create().length;

        for (int value : new int[] {0, -1, size - 1, size + 1, Integer.MAX_VALUE, Integer.MIN_VALUE}) assertRefused(patchInt(8, value));
        for (int value : new int[] {0, 1, 3, 16, 17, -1, Integer.MAX_VALUE, 0x10000000}) assertRefused(patchInt(80, value));

        for (int row : new int[] {96, 112})
            for (int value : new int[] {0, -1, -16, 1, 144, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
                assertRefused(patchInt(row + 4, value));
                assertRefused(patchInt(row + 8, value));
            }
    }

    @Test
    @DisplayName("A block stands there once")
    void testDoubleBlock() {
        assertRefused(patch(112, "OBJS".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    @DisplayName("A cut or longer file is refused at every length")
    void testLengths() {
        byte[] content = create();

        for (int length = 0; length < content.length; length++) assertRefused(Arrays.copyOf(content, length));
        assertRefused(Arrays.copyOf(content, content.length + 1));

        // A file that also corrects its size still has a loose end.
        ByteBuffer longer = ByteBuffer.wrap(Arrays.copyOf(content, content.length + 16)).order(ByteOrder.LITTLE_ENDIAN);

        longer.putInt(8, content.length + 16);
        assertRefused(longer.array());
    }

    @Test
    @DisplayName("Random damage gives a refusal or a file, never another error")
    void testFuzz() {
        Random random = new Random(7);

        for (int round = 0; round < 50_000; round++) {
            byte[] content = create();

            for (int i = 0; i <= round % 4; i++) content[random.nextInt(128)] = (byte) random.nextInt(256);

            try {
                MapHeader header = MapHeader.read(content);

                Assertions.assertTrue(header.base() >= 40 && header.base() <= 49 && !header.name().isEmpty());
            } catch (InvalidMapException refused) {
                Assertions.assertNotNull(refused.getMessage());
            }
        }
    }
}
