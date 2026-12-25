package com.openrac.server.game.maps;

import com.google.gson.Gson;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.utils.auth.MinisignKey;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Reads maps from a site of its own, good and bad, and checks what is taken.
 */

@DisplayName("Map Site Tests")
class MapSiteTests {
    private MapSiteServer server;

    @BeforeEach
    void setUp() throws Exception {
        server = new MapSiteServer();
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    /**
     * @param total What the maps may take in memory.
     * @return The site as a server reads it.
     */

    private MapSite open(long total) throws GeneralSecurityException {
        return new MapSite(server.createFetcher(), MinisignKey.read(server.getKey()), new MapNumbers(), total);
    }

    /**
     * @param site A site.
     * @return The names of its maps after one more refresh.
     */

    private static List<String> refresh(MapSite site) throws InterruptedException {
        site.refresh(List.of());

        return site.getMaps().stream().map(map -> map.header().name()).toList();
    }

    @Test
    @DisplayName("Maps on the site are taken, each downloaded once, and leave with the list")
    void testFollow() throws Exception {
        Map<String, Object> first = server.put("Arena");
        Map<String, Object> second = server.put("Bridge");

        try (MapSite site = open(10_000)) {
            server.publish(1, first, MapSiteServer.planet(), second);
            Assertions.assertEquals(List.of("Arena", "Bridge"), refresh(site));

            CustomMap bridge = site.getMaps().get(1);

            server.getAsked().clear();
            server.publish(2, second);
            Assertions.assertEquals(List.of("Bridge"), refresh(site));
            Assertions.assertSame(bridge, site.getMaps().getFirst());
            Assertions.assertEquals(List.of("maps.json", "maps.json.minisig"), server.getAsked());
        }
    }

    @Test
    @DisplayName("A map comes from its maker's repository, and from nowhere else")
    void testAddress() {
        for (String repository : List.of("https://github.com/kate/maps", "https://git.openrac.dev/OpenRAC/openrac-mods"))
            Assertions.assertEquals(repository + "/releases/download/v1.0.0/docks.openrac-map", read(repository, "docks.openrac-map").getFirst().address().toString());

        for (String repository : List.of("http://github.com/kate/maps", "https://github.com.example.org/kate/maps", "https://127.0.0.1/kate/maps", "https://github.com/kate/maps/../x"))
            Assertions.assertThrows(IllegalStateException.class, () -> read(repository, "docks.openrac-map"));

        Assertions.assertThrows(IllegalStateException.class, () -> read("https://github.com/kate/maps", "../docks.openrac-map"));
    }

    /**
     * @param repository The repository of the only map in a list.
     * @param asset Its file's name.
     * @return The list as it is read.
     */

    private static List<SiteMap> read(String repository, String asset) {
        Map<String, Object> file = Map.of("asset", asset, "sha256", "00", "size", 1);
        Map<String, Object> version = Map.of("tag", "v1.0.0", "released", "2026-12-20T00:00:00Z", "maps", Map.of("online", file));
        Map<String, Object> map = Map.of("id", "docks", "repo", repository, "versions", List.of(version));

        return SiteMap.read(new Gson().toJsonTree(Map.of("format", 1, "mods", List.of(map))).getAsJsonObject());
    }

    @Test
    @DisplayName("Too many maps leave the oldest out")
    void testTooMany() throws Exception {
        server.publish(1, server.put("Arena"), server.put("Bridge"), server.put("Canyon"));

        try (MapSite site = open(900)) {
            Assertions.assertEquals(List.of("Arena", "Bridge"), refresh(site));
        }
    }

    @Test
    @DisplayName("A list that is changed, old, foreign or missing changes nothing")
    void testBadLists() throws Exception {
        Map<String, Object> arena = server.put("Arena");
        Map<String, Object> bridge = server.put("Bridge");

        try (MapSite site = open(10_000)) {
            server.publish(5, arena);
            Assertions.assertEquals(List.of("Arena"), refresh(site));

            server.publish(4, bridge);
            Assertions.assertEquals(List.of("Arena"), refresh(site));

            // The key's other lists.
            server.publish("OpenRAC mod index, serial 6", 6, bridge);
            Assertions.assertEquals(List.of("Arena"), refresh(site));

            server.publish(7, bridge);
            server.getFiles().computeIfPresent("maps.json", (name, list) -> MapSiteServer.join(list, new byte[] {' '}));
            Assertions.assertEquals(List.of("Arena"), refresh(site));

            server.changeKey();
            server.publish(8, bridge);
            Assertions.assertEquals(List.of("Arena"), refresh(site));

            server.getFiles().clear();
            Assertions.assertEquals(List.of("Arena"), refresh(site));
        }
    }

    @Test
    @DisplayName("A file that is changed, too long, missing or no map is skipped alone, and tried again")
    void testBadFiles() throws Exception {
        Map<String, Object> bad = server.put("Arena");
        String asset = "arena-1.0.0-online.openrac-map";
        byte[] good = server.getFiles().get(asset);
        byte[] changed = good.clone();

        changed[changed.length - 1] ^= 1;
        server.publish(1, bad, server.put("Bridge"), server.put("Canyon", "no map at all".getBytes(StandardCharsets.UTF_8)));

        try (MapSite site = open(10_000)) {
            for (byte[] content : Arrays.asList(changed, Arrays.copyOf(good, good.length + 1), null)) {
                // Null stands for a file that is not there.
                if (content == null) server.getFiles().remove(asset);
                else server.getFiles().put(asset, content);

                Assertions.assertEquals(List.of("Bridge"), refresh(site));
            }

            server.getFiles().put(asset, good);
            Assertions.assertEquals(List.of("Arena", "Bridge"), refresh(site));
        }
    }
}
