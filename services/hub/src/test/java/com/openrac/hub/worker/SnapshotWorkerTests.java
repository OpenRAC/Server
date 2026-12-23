package com.openrac.hub.worker;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.PlayerFixture;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.SnapshotAssembly;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;

/**
 * Sends a checkpoint of the name log over a link and assembles it again, with the same signed bytes a region gets.
 */

public class SnapshotWorkerTests extends PlayerFixture {

    @Nested
    @DisplayName("Transfer Tests")
    class TransferTests {

        @Test
        @DisplayName("Verify sequence and signature before committing, then apply the tail")
        public void testTransfer(@TempDir Path folder) {
            long now = Instant.now().getEpochSecond();

            submit(START, now);

            EmbeddedChannel link = new EmbeddedChannel();

            SnapshotWorker.publish(link, log, hub);

            HubPacket packet = link.readOutbound();
            byte[] part = Arrays.copyOfRange(packet.toByteArray(), 2, packet.size());
            Path file = folder.resolve("names.mv");

            try (NameLog replica = new NameLog(hub.publicKey(), Set.of(), file)) {
                // One changed bit anywhere spoils the transfer.
                for (int position : new int[] {7, 15, part.length - 1}) {
                    part[position] ^= 1;

                    Assertions.assertThrows(IllegalArgumentException.class, () -> new SnapshotAssembly().accept(new InputBuffer(part), replica));
                    Assertions.assertEquals(0, replica.getSize());

                    part[position] ^= 1;
                }

                Assertions.assertTrue(new SnapshotAssembly().accept(new InputBuffer(part), replica));

                submit(CLAIM_NICK, now + 1);
                replica.accept(log.getEntry(2));
            }

            try (NameLog reopened = new NameLog(hub.publicKey(), Set.of(), file)) {
                Assertions.assertEquals(log.getHash(), reopened.getHash());
            }

            Assertions.assertThrows(IllegalArgumentException.class, () -> new NameLog(TestKeys.create().publicKey(), Set.of(), file));

            link.finishAndReleaseAll();
        }
    }
}
