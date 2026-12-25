package com.openrac.server.worker;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.Client;
import com.openrac.server.MapTestCase;
import com.openrac.server.controllers.MapController;
import com.openrac.server.game.maps.CustomMap;
import com.openrac.server.game.maps.MapFiles;
import com.openrac.server.game.maps.MapSiteServer;
import com.openrac.server.system.constants.MapConstants;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Drops files into the folder of a running server and checks that players hear of them.
 */

@DisplayName("Map Worker Tests")
class MapWorkerTests extends MapTestCase {
    @TempDir
    Path directory;

    /**
     * @return A worker of the folder whose site cannot be reached.
     */

    private MapWorker createWorker() {
        return new MapWorker(directory, MapSiteServer.createFetcher(1), MapConstants.SITE_KEY);
    }

    @Test
    @DisplayName("A file dropped in is offered without a restart, and gone again with the file")
    void testDrop() throws IOException {
        byte[] content = MapFiles.create(43, "Drop", 300);

        try (MapWorker worker = createWorker()) {
            worker.look();

            Client client = connectExtended("Ratchet", CapabilityConstants.EXT_MAPS);

            Assertions.assertEquals(16, readOffer(client).length);
            Files.write(directory.resolve("drop.openrac-map"), content);
            worker.look();
            client.assertSilent();
            worker.look();
            readOffer(client, new CustomMap(1, MapFiles.digest(content), MapFiles.createMap(1, 43, "Drop", 300).header(), content));

            String code = createRoom(client, MapFiles.createMap(1, 43, "Drop", 300));

            Files.delete(directory.resolve("drop.openrac-map"));
            worker.look();
            // The room it plays in still has it.
            client.assertSilent();
            Assertions.assertFalse(code.isEmpty());
        }
    }

    @Test
    @DisplayName("Maps of openrac.dev/mods come by themselves, beside the folder's and without twins")
    void testSite() throws Exception {
        try (MapSiteServer server = new MapSiteServer(); MapWorker worker = new MapWorker(directory, server.createFetcher(), server.getKey())) {
            Files.write(directory.resolve("bridge.openrac-map"), MapFiles.create(43, "Bridge", 300));
            Files.write(directory.resolve("own.openrac-map"), MapFiles.create(43, "Own", 300));
            server.publish(1, server.put("Arena"), server.put("Bridge"));
            worker.refresh();
            worker.look();
            worker.look();
            Assertions.assertEquals(List.of("Arena", "Bridge", "Own"), MapController.getOffered().stream().map(map -> map.header().name()).toList());

            // The folder's copy takes over from the site's.
            server.publish(2);
            worker.refresh();
            worker.look();
            Assertions.assertEquals(List.of("Bridge", "Own"), MapController.getOffered().stream().map(map -> map.header().name()).toList());
        }
    }

    @Test
    @DisplayName("One line at the start says whether maps are on, where they are and how many")
    void testStart() throws Exception {
        PrintStream previous = System.out;
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        Files.write(directory.resolve("drop.openrac-map"), MapFiles.create(43, "Drop", 300));

        try (PrintStream stream = new PrintStream(output); MapWorker off = createWorker(); MapWorker on = createWorker()) {
            System.setOut(stream);
            off.start(false);
            Assertions.assertFalse(MapController.isOpen());

            for (int i = 0; i < 4; i++) on.look();
        } finally {
            System.setOut(previous);
        }

        String log = output.toString();

        Assertions.assertTrue(log.contains("Custom maps are off."), log);
        Assertions.assertEquals(1, log.lines().filter(line -> line.contains("Custom maps are on: those of openrac.dev/mods come by themselves, and 1 in " + directory + ".")).count(), log);
    }
}
