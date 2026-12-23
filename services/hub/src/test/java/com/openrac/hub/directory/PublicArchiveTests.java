package com.openrac.hub.directory;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.hub.PlayerFixture;
import com.openrac.hub.database.MemoryHubStorage;
import com.openrac.hub.tools.NameArchive;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

/**
 * Checks the public export of the name log, and the hub that is filled from it.
 */

public class PublicArchiveTests extends PlayerFixture {

    @Nested
    @DisplayName("Archive Tests")
    class ArchiveTests {

        @Test
        @DisplayName("The hourly copy checks monthly files before publication")
        public void testArchive(@TempDir Path folder) throws IOException {
            submit(START, 1);
            PublicArchive.write(log, hub, folder, Instant.ofEpochSecond(2));
            submit(CLAIM_NICK, 3);
            submit(RENAME_NEWNICK, 3000000);
            PublicArchive.write(log, hub, folder, Instant.ofEpochSecond(3000001));

            String[] arguments = {folder.toString(), hub.publicKey()};

            NameArchive.main(arguments);

            MemoryHubStorage empty = new MemoryHubStorage();
            Directory replacement = new Directory(empty, hub);

            replacement.restore(folder);

            Assertions.assertEquals(log.getHash(), replacement.getLog().getHash());
            Assertions.assertEquals(log.getProfile(root), new Directory(empty, hub).getLog().getProfile(root));
            Assertions.assertEquals(log.getProfile(root).id() + 1, empty.getAccounts().allocateId());
            Assertions.assertThrows(IllegalArgumentException.class, () -> replacement.restore(folder));

            Files.writeString(folder.resolve("1970-01.log"), log.getEntry(2));

            Assertions.assertThrows(IllegalArgumentException.class, () -> NameArchive.main(arguments));

            MemoryHubStorage untouched = new MemoryHubStorage();

            Assertions.assertThrows(IllegalArgumentException.class, () -> new Directory(untouched, hub).restore(folder));
            Assertions.assertTrue(untouched.getIdentities().findEntries().isEmpty());
        }
    }
}
