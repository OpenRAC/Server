package com.openrac.hub.directory;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.PlayerFixture;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Checks a replica that follows the hub's log from outside.
 */

public class NameLogTests extends PlayerFixture {

    @Nested
    @DisplayName("Replica Tests")
    class ReplicaTests {

        @Test
        @DisplayName("Replicas check ordering, signatures, snapshots and persisted state")
        public void testReplica(@TempDir Path folder) {
            submit(START, 1);
            submit(CLAIM_NICK, 2);

            List<String> snapshot = log.createSnapshot(hub, 2);

            submit(RENAME_NEWNICK, 3);

            Path file = folder.resolve("index");

            try (NameLog replica = new NameLog(hub.publicKey(), Set.of(), file)) {
                Assertions.assertThrows(IllegalArgumentException.class, () -> replica.accept(log.getEntry(2)));
                Assertions.assertThrows(IllegalArgumentException.class, () -> replica.accept(log.getEntry(1) + "0"));

                List<String> altered = new ArrayList<>(snapshot);

                altered.set(0, altered.getFirst().replace("Nick", "N1ck"));

                Assertions.assertThrows(IllegalArgumentException.class, () -> replica.restore(altered));

                replica.restore(snapshot);
                replica.accept(log.getEntry(3));

                Assertions.assertEquals(log.getHash(), replica.getHash());
            }

            try (NameLog reopened = new NameLog(hub.publicKey(), Set.of(), file)) {
                Assertions.assertEquals(log.getProfile(root), reopened.getProfile(root));
                Assertions.assertEquals(NameStatus.TAKEN, reopened.getStatus("Nick", "", 4));
            }
        }

        @Test
        @DisplayName("A new replica takes a good snapshot after refusing a bad one")
        public void testRefusedSnapshot(@TempDir Path folder) {
            submit(START, 1);
            submit(CLAIM_NICK, 2);

            List<String> snapshot = log.createSnapshot(hub, 2);
            SnapshotManifest manifest = SnapshotManifest.read(snapshot.getLast(), hub.publicKey());

            // The same player twice, under a manifest the hub really signed.
            List<String> rows = List.of(snapshot.getFirst(), snapshot.getFirst());
            String digest = PlayerKeys.hash(String.join("\n", rows));
            List<String> refused = new ArrayList<>(rows);

            refused.add(new SnapshotManifest(manifest.number(), manifest.hash(), manifest.time(), digest).sign(hub));

            try (NameLog replica = new NameLog(hub.publicKey(), Set.of(), folder.resolve("index"))) {
                Assertions.assertThrows(IllegalArgumentException.class, () -> replica.restore(refused));
                Assertions.assertEquals(0, replica.getSize());

                replica.restore(snapshot);

                Assertions.assertEquals(log.getHash(), replica.getHash());
            }
        }
    }
}
