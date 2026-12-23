package com.openrac.server.database;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.server.game.modset.ModSetValidator;
import com.openrac.server.game.modset.ModSets;
import com.openrac.server.system.constants.ModSetConstants;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The life of a stored mod set: its code, its expiry and eviction, and its file.
 */

@DisplayName("Mod Set Store")
class ModSetStoreTests {
    private static final long DAY = 86_400_000L;

    private final AtomicLong time = new AtomicLong(1_000);
    private final Deque<String> codes = new ArrayDeque<>(List.of("AAAAAAAA", "BBBBBBBB", "CCCCCCCC", "DDDDDDDD"));

    private ModSetStore store(int capacity) {
        return new ModSetStore(capacity, 30 * DAY, time::get, codes::removeFirst);
    }

    @Test
    @DisplayName("A set comes back by its code")
    public void testPutGet() {
        ModSetStore store = store(10);
        byte[] body = { 1, 2, 3 };

        Assertions.assertEquals("AAAAAAAA", store.put(body, "h1"));
        Assertions.assertArrayEquals(body, store.get("AAAAAAAA"));
        Assertions.assertNull(store.get("ZZZZZZZZ"));
    }

    @Test
    @DisplayName("The same set keeps its code and refreshes its life")
    public void testDedupe() {
        ModSetStore store = store(10);

        String first = store.put(new byte[] { 1 }, "h1");

        time.addAndGet(20 * DAY);

        Assertions.assertEquals(first, store.put(new byte[] { 1 }, "h1"));
        Assertions.assertEquals(1, store.getSize());

        time.addAndGet(20 * DAY);

        Assertions.assertNotNull(store.get(first));
    }

    @Test
    @DisplayName("A set not read for 30 days is gone, and each read refreshes it")
    public void testExpiry() {
        ModSetStore store = store(10);
        String code = store.put(new byte[] { 1 }, "h1");

        time.addAndGet(29 * DAY);
        Assertions.assertNotNull(store.get(code));

        time.addAndGet(29 * DAY);
        Assertions.assertNotNull(store.get(code));

        time.addAndGet(31 * DAY);
        Assertions.assertNull(store.get(code));
        Assertions.assertEquals(0, store.getSize());
    }

    @Test
    @DisplayName("An expired set can be stored again under a new code")
    public void testExpiredAgain() {
        ModSetStore store = store(10);
        String first = store.put(new byte[] { 1 }, "h1");

        time.addAndGet(31 * DAY);

        Assertions.assertNotEquals(first, store.put(new byte[] { 1 }, "h1"));
    }

    @Test
    @DisplayName("A code already taken is never overwritten")
    public void testCollision() {
        Deque<String> repeats = new ArrayDeque<>(List.of("AAAAAAAA", "AAAAAAAA", "BBBBBBBB"));
        ModSetStore store = new ModSetStore(10, 30 * DAY, time::get, repeats::removeFirst);

        byte[] first = { 1 };
        byte[] second = { 2 };

        Assertions.assertEquals("AAAAAAAA", store.put(first, "h1"));
        Assertions.assertEquals("BBBBBBBB", store.put(second, "h2"));
        Assertions.assertArrayEquals(first, store.get("AAAAAAAA"));
    }

    @Test
    @DisplayName("Past its capacity the store drops the set read longest ago")
    public void testEviction() {
        ModSetStore store = store(2);
        String first = store.put(new byte[] { 1 }, "h1");
        String second = store.put(new byte[] { 2 }, "h2");

        // The first is now the fresher of the two.
        store.get(first);

        String third = store.put(new byte[] { 3 }, "h3");

        Assertions.assertNotNull(store.get(first));
        Assertions.assertNull(store.get(second));
        Assertions.assertNotNull(store.get(third));
    }

    @Test
    @DisplayName("Generated codes are 8 characters of the alphabet")
    public void testRandomCodes() {
        String code = new ModSetStore().put(new byte[] { 1 }, "h1");

        Assertions.assertEquals(8, code.length());
        Assertions.assertTrue(code.chars().allMatch(c -> ModSetConstants.CODE_ALPHABET.indexOf(c) >= 0));
    }

    @Test
    @DisplayName("A saved store loads with its codes, read times and dedupe")
    public void testPersistence(@TempDir Path folder) throws IOException {
        Path file = folder.resolve("sub/modsets.bin");
        ModSetStore store = store(10);
        byte[] body = ModSets.deflate(ModSets.create());
        String code = store.put(body, ModSetValidator.class.getSimpleName());

        time.addAndGet(10 * DAY);
        store.save(file);

        ModSetStore loaded = new ModSetStore(10, 30 * DAY, time::get, () -> "XXXXXXXX");

        loaded.load(file);

        Assertions.assertArrayEquals(body, loaded.get(code));

        time.addAndGet(31 * DAY);

        ModSetStore late = new ModSetStore(10, 30 * DAY, time::get, () -> "XXXXXXXX");

        late.load(file);

        Assertions.assertEquals(0, late.getSize());
    }

    @Test
    @DisplayName("A missing file is an empty store, a foreign one an error")
    public void testBadFile(@TempDir Path folder) throws IOException {
        Path file = folder.resolve("modsets.bin");
        ModSetStore store = store(10);

        store.load(file);

        Assertions.assertEquals(0, store.getSize());

        Files.write(file, new byte[] { 1, 2, 3, 4, 5, 6, 7, 8 });

        Assertions.assertThrows(IOException.class, () -> store.load(file));
    }
}
