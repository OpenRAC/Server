package com.openrac.server.game.maps;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * Puts files into a maps folder as owners and strangers would, and checks what is offered.
 */

@DisplayName("Map Folder Tests")
class MapFolderTests {
    private static final int MAX_FILE = 10_000;

    @TempDir
    Path directory;

    /**
     * @return A folder with small limits.
     */

    private MapFolder open() {
        return new MapFolder(directory, MAX_FILE, 100_000, new MapNumbers());
    }

    /**
     * Writes a file.
     * @param name Its name.
     * @param content Its bytes.
     * @throws IOException If it cannot be written.
     */

    private void write(String name, byte[] content) throws IOException {
        Files.write(directory.resolve(name), content);
    }

    /**
     * Looks at the folder as often as a new file needs.
     * @param folder The folder.
     * @return The names of the maps on offer.
     */

    private static List<String> settle(MapFolder folder) {
        folder.scan(List.of());
        folder.scan(List.of());

        return getNames(folder);
    }

    /**
     * @param folder The folder.
     * @return The names of the maps on offer.
     */

    private static List<String> getNames(MapFolder folder) {
        return folder.getMaps().stream().map(map -> map.header().name()).toList();
    }

    /**
     * Runs something and collects what it logs.
     * @param action What to run.
     * @return The log.
     */

    private static String log(Runnable action) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PrintStream previous = System.out;

        try (PrintStream stream = new PrintStream(output)) {
            System.setOut(stream);
            action.run();
        } finally {
            System.setOut(previous);
        }

        return output.toString();
    }

    @Test
    @DisplayName("A file is taken at the second look that finds it the same")
    void testTwoLooks() throws IOException {
        MapFolder folder = open();
        byte[] content = MapFiles.create(41, "Docks", 500);

        write("docks.openrac-map", Arrays.copyOf(content, 300));
        folder.scan(List.of());
        // The copy goes on, so the next look starts again.
        write("docks.openrac-map", content);
        folder.scan(List.of());
        Assertions.assertEquals(List.of(), getNames(folder));

        folder.scan(List.of());

        CustomMap map = folder.getMaps().getFirst();

        Assertions.assertEquals(1, map.number());
        Assertions.assertArrayEquals(content, map.content());
        Assertions.assertArrayEquals(MapFiles.digest(content), map.digest());

        // Nothing is read or numbered again.
        folder.scan(List.of());
        Assertions.assertSame(map, folder.getMaps().getFirst());
    }

    @Test
    @DisplayName("A file that stalls half way is taken once it is whole")
    void testStalledCopy() throws IOException {
        MapFolder folder = open();
        byte[] content = MapFiles.create(41, "Docks", 500);

        write("docks.openrac-map", Arrays.copyOf(content, 300));
        Assertions.assertTrue(log(() -> settle(folder)).contains("Skipped docks.openrac-map: it is not complete"));

        write("docks.openrac-map", content);
        Assertions.assertEquals(List.of("Docks"), settle(folder));
    }

    @Test
    @DisplayName("A new version replaces the old map and gets a new number, an old one its old number")
    void testReplace() throws IOException {
        MapFolder folder = open();
        Path file = directory.resolve("docks.openrac-map");

        write("docks.openrac-map", MapFiles.create(41, "One", 100));
        settle(folder);
        write("docks.openrac-map", MapFiles.create(41, "Two", 200));
        Files.setLastModifiedTime(file, FileTime.fromMillis(1_000_000));
        folder.scan(List.of());
        // The old one stays until the new one is checked.
        Assertions.assertEquals(List.of("One"), getNames(folder));
        folder.scan(List.of());
        Assertions.assertEquals(List.of("Two"), getNames(folder));
        Assertions.assertEquals(2, folder.getMaps().getFirst().number());

        write("docks.openrac-map", MapFiles.create(41, "One", 100));
        Assertions.assertEquals(List.of("One"), settle(folder));
        Assertions.assertEquals(1, folder.getMaps().getFirst().number());

        write("docks.openrac-map", new byte[500]);

        String log = log(() -> settle(folder));

        Assertions.assertEquals(List.of(), getNames(folder));
        Assertions.assertTrue(log.contains("Its old map \"One\" by Tester is no longer offered."), log);
    }

    @Test
    @DisplayName("Links, folders and other names are left alone, and nothing is ever written")
    void testOnlyFiles(@TempDir Path outside) throws IOException {
        byte[] content = MapFiles.create(41, "Secret", 500);
        Path target = Files.write(outside.resolve("secret.openrac-map"), content);

        Files.createSymbolicLink(directory.resolve("link.openrac-map"), target);
        Files.createSymbolicLink(directory.resolve("folder"), outside);
        Files.write(Files.createDirectory(directory.resolve("maps.openrac-map")).resolve("inner.openrac-map"), content);
        write("map.zip", content);
        write("map.openrac-map.part", content);

        List<Path> before = list();

        Assertions.assertEquals(List.of(), settle(open()));
        Assertions.assertEquals(before, list());
    }

    /**
     * @return Everything in the folder.
     * @throws IOException If it cannot be read.
     */

    private List<Path> list() throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.sorted().toList();
        }
    }

    @Test
    @DisplayName("A bad file is skipped with one line, and the good ones stay")
    void testBadFiles() throws IOException {
        MapFolder folder = open();

        write("empty.openrac-map", new byte[0]);
        write("noise.openrac-map", "hello".repeat(100).getBytes(StandardCharsets.UTF_8));
        write("large.openrac-map", MapFiles.create(41, "Large", MAX_FILE));
        write("good.openrac-map", MapFiles.create(41, "Good", 100));

        String log = log(() -> {
            for (int i = 0; i < 5; i++) folder.scan(List.of());
        });

        Assertions.assertEquals(List.of("Good"), getNames(folder));
        Assertions.assertEquals(3, log.lines().filter(line -> line.contains("Skipped")).count(), log);
        Assertions.assertTrue(log.contains("Skipped large.openrac-map: it has 10 KB, and the most is 10 KB") || log.contains("Skipped large.openrac-map"), log);
        Assertions.assertTrue(log.contains("Took good.openrac-map: map \"Good\" by Tester is offered (1 KB)."), log);
    }

    @Test
    @DisplayName("A file name cannot forge a line in the log")
    void testLogName() throws IOException {
        write("x\n[Error] hacked\u001b[2J.openrac-map", new byte[10]);

        String log = log(() -> settle(open()));

        Assertions.assertEquals(1, log.lines().count(), log);
        Assertions.assertTrue(log.contains("x?[Error] hacked?[2J.openrac-map"), log);
    }

    @Test
    @DisplayName("Two copies of one file are one map, until both are gone")
    void testDuplicates() throws IOException {
        MapFolder folder = open();
        byte[] content = MapFiles.create(41, "Docks", 500);

        write("a.openrac-map", content);
        write("b.openrac-map", content);
        Assertions.assertEquals(List.of("Docks"), settle(folder));

        Files.delete(directory.resolve("a.openrac-map"));
        folder.scan(List.of());
        Assertions.assertEquals(List.of("Docks"), getNames(folder));

        Files.delete(directory.resolve("b.openrac-map"));
        Assertions.assertTrue(log(() -> folder.scan(List.of())).contains("b.openrac-map is gone, map \"Docks\" by Tester is no longer offered."));
        Assertions.assertEquals(List.of(), getNames(folder));
    }

    @Test
    @DisplayName("At most 64 maps are offered, and a free place is taken")
    void testCount() throws IOException {
        MapFolder folder = open();

        for (int i = 0; i < 66; i++) write("map%02d.openrac-map".formatted(i), MapFiles.create(41, "Map %02d".formatted(i), 16));

        Assertions.assertEquals(64, settle(folder).size());
        Assertions.assertFalse(getNames(folder).contains("Map 64"));

        Files.delete(directory.resolve("map00.openrac-map"));
        folder.scan(List.of());
        Assertions.assertEquals(64, folder.getMaps().size());
        Assertions.assertTrue(getNames(folder).contains("Map 64"));
    }

    @Test
    @DisplayName("The maps stay within their memory, and maps in use count")
    void testMemory() throws IOException {
        MapFolder folder = new MapFolder(directory, MAX_FILE, 1_500, new MapNumbers());
        CustomMap used = MapFiles.createMap(9, 41, "Used", 700);

        write("a.openrac-map", MapFiles.create(41, "A", 500));
        write("b.openrac-map", MapFiles.create(41, "B", 500));
        folder.scan(List.of(used));

        String log = log(() -> {
            folder.scan(List.of(used));
            folder.scan(List.of(used));
        });

        Assertions.assertEquals(List.of("A"), getNames(folder));
        Assertions.assertEquals(1, log.lines().filter(line -> line.contains("Skipped b.openrac-map: all maps together")).count(), log);

        // The room ended.
        folder.scan(List.of());
        Assertions.assertEquals(List.of("A", "B"), getNames(folder));
    }

    @Test
    @DisplayName("A map that a room still plays is the same map when its file comes back")
    void testUsedMap() throws IOException {
        MapFolder folder = open();
        byte[] content = MapFiles.create(41, "Docks", 500);

        write("a.openrac-map", content);
        settle(folder);

        CustomMap map = folder.getMaps().getFirst();

        Files.delete(directory.resolve("a.openrac-map"));
        folder.scan(List.of(map));
        Assertions.assertEquals(List.of(), folder.getMaps());

        write("a.openrac-map", content);
        folder.scan(List.of(map));
        folder.scan(List.of(map));
        Assertions.assertSame(map, folder.getMaps().getFirst());
    }

    @Test
    @DisplayName("A missing folder is no problem, never made, and read once it is there")
    void testMissingFolder() throws IOException {
        Path missing = directory.resolve("later");
        MapFolder folder = new MapFolder(missing, MAX_FILE, 100_000, new MapNumbers());
        String log = log(() -> settle(folder));

        Assertions.assertEquals("", log);
        Assertions.assertFalse(Files.exists(missing));

        Files.write(Files.createDirectory(missing).resolve("a.openrac-map"), MapFiles.create(41, "A", 100));
        Assertions.assertEquals(List.of("A"), settle(folder));

        Files.delete(missing.resolve("a.openrac-map"));
        Files.delete(missing);
        folder.scan(List.of());
        Assertions.assertEquals(List.of(), getNames(folder));
    }
}
