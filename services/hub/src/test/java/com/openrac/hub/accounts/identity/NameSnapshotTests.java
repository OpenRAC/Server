package com.openrac.hub.accounts.identity;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.TestKeys;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.HubPacket;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Exercise the same signed bytes as the registered hub link. */
@DisplayName("Name snapshot transfer")
class NameSnapshotTests {
    @Test
    @DisplayName("Verify sequence and signature before committing, then apply the tail")
    void bootstrap(@TempDir Path dir) throws Exception {
        TestKeys key = TestKeys.create();
        Directory hub = new Directory(new MemoryAccountStore(), key);
        List<String> records = new String(getClass().getResourceAsStream("/public-records.txt").readAllBytes(),
                StandardCharsets.UTF_8).lines().toList();
        long now = Instant.now().getEpochSecond();
        hub.request("apply:" + records.getFirst(), "", now);
        EmbeddedChannel link = new EmbeddedChannel();
        NameSnapshot.publish(link, hub.getLog(), key);
        HubPacket packet = link.readOutbound();
        byte[] part = java.util.Arrays.copyOfRange(packet.toByteArray(), 2, packet.size());
        Path path = dir.resolve("names.mv");
        try (NameLog log = new NameLog(key.publicKey(), Set.of(), path)) {
            for (int at : new int[]{7, 15, part.length - 1}) {
                part[at] ^= 1;
                Assertions.assertThrows(IllegalArgumentException.class, () -> new NameSnapshot().accept(new InputBuffer(part), log));
                Assertions.assertEquals(0, log.size());
                part[at] ^= 1;
            }
            Assertions.assertTrue(new NameSnapshot().accept(new InputBuffer(part), log));
            hub.request("apply:" + records.get(1), "", now + 1);
            log.accept(hub.getLog().entry(2));
        }
        try (NameLog log = new NameLog(key.publicKey(), Set.of(), path)) {
            Assertions.assertEquals(hub.getLog().hash(), log.hash());
        }
        Assertions.assertThrows(IllegalArgumentException.class, () -> new NameLog(TestKeys.create().publicKey(), Set.of(), path));
        link.finishAndReleaseAll();
    }
}
