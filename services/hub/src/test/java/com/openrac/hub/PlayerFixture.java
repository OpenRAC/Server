package com.openrac.hub;

import org.junit.jupiter.api.BeforeEach;

import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.database.MemoryHubStorage;
import com.openrac.hub.directory.Change;
import com.openrac.hub.directory.Directory;
import com.openrac.hub.directory.NameLog;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.List;

/**
 * A hub with its keys and the public records of three launcher accounts, whose keys the tests hold. Rust wrote
 * the records, so every test also checks its signatures with Java's.
 */

public abstract class PlayerFixture {
    // Where the file holds the first player's records.
    protected static final int START = 0;
    protected static final int CLAIM_NICK = 1;
    protected static final int CLAIM_NICK_WITH_PASSWORD = 2;
    protected static final int RENAME_NEWNICK = 3;
    protected static final int RENAME_NICK = 4;

    protected final MemoryHubStorage storage = new MemoryHubStorage();
    protected List<String> records;
    protected TestKeys hub;
    protected Directory directory;
    protected NameLog log;
    protected String root; // The first player.
    protected ServerKey device;
    protected long ticks; // The monotonic clock, in milliseconds.

    /**
     * Gives each test an empty hub.
     * @throws GeneralSecurityException If the key cannot be created.
     */

    @BeforeEach
    public void createDirectory() throws GeneralSecurityException {
        records = readRecords();
        hub = TestKeys.create();

        reopenDirectory();

        Change start = Change.read(records.get(START));

        root = start.root();
        device = TestKeys.fixture(11, start.value());
    }

    /**
     * @return The public records, one signed change a line.
     */

    public static List<String> readRecords() {
        try (InputStream file = PlayerFixture.class.getResourceAsStream("/public-records.txt")) {
            return new String(file.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /**
     * Starts the hub again on what it stored.
     */

    protected void reopenDirectory() {
        directory = new Directory(storage, hub, () -> ticks);
        log = directory.getLog();
    }

    /**
     * Applies one of the public records.
     * @param index Its line.
     * @param now The hub's time, in seconds.
     * @return The hub's reply.
     */

    protected String submit(int index, long now) {
        return directory.request("apply:" + records.get(index), "", now);
    }

    /**
     * Signs an identity change and applies it.
     * @param change The change after its prefix: identity, version, action, author, value and work.
     * @param author The key that signs it.
     * @param now The hub's time, in seconds.
     * @return The hub's reply.
     */

    protected String change(String change, ServerKey author, long now) {
        return directory.request("apply:" + TestKeys.sign("openrac-id-v1:" + change, author), "", now);
    }

    /**
     * Asks whether a name can be claimed, as a launcher does.
     * @param name The name.
     * @param identity The asking identity, or empty.
     * @param now The hub's time, in seconds.
     * @return The hub's reply.
     */

    protected String check(String name, String identity, long now) {
        String request = "check:" + toHex(name) + (identity.isEmpty() ? "" : ":" + identity);
        return directory.request(request, "", now);
    }

    /**
     * @param text An ASCII text.
     * @return It in hex, as requests carry names and places.
     */

    protected static String toHex(String text) {
        return HexFormat.of().formatHex(text.getBytes(StandardCharsets.US_ASCII));
    }
}
