package com.openrac.server.game.maps;

import com.google.gson.Gson;

import com.sun.net.httpserver.HttpServer;

import com.openrac.common.utils.HashUtils;
import com.openrac.common.utils.auth.Ed25519Utils;
import com.openrac.common.utils.auth.MinisignKey;
import com.openrac.server.system.constants.MapConstants;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A map site on this machine with a key of its own, as openrac.dev/mods publishes maps.
 */

public final class MapSiteServer implements AutoCloseable {
    private static final byte[] keyId = {1, 2, 3, 4, 5, 6, 7, 8};

    private final Map<String, byte[]> files = new ConcurrentHashMap<>();
    private final List<String> asked = new CopyOnWriteArrayList<>();

    private final HttpServer server;
    private KeyPair pair = Ed25519Utils.generate();

    /**
     * Opens a site with nothing on it.
     */

    public MapSiteServer() throws IOException, GeneralSecurityException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);

        server.createContext("/", exchange -> {
            String name = exchange.getRequestURI().getPath().substring(1);
            byte[] content = files.get(name);

            asked.add(name);
            exchange.sendResponseHeaders(content == null ? 404 : 200, content == null ? -1 : content.length);

            try (OutputStream body = exchange.getResponseBody()) {
                // A missing file has no body.
                if (content != null) body.write(content);
            } catch (IOException gone) {
                // The reader hangs up on a file that is too large.
            }
        });
        server.start();
    }

    /**
     * Closes the site.
     */

    @Override
    public void close() {
        server.stop(0);
    }

    /**
     * @return A reader of this site.
     */

    public SiteFetcher createFetcher() {
        return createFetcher(server.getAddress().getPort());
    }

    /**
     * @param port A port of this machine. Nothing listens on 1.
     * @return A reader that asks there for the last part of each address.
     */

    public static SiteFetcher createFetcher(int port) {
        return new SiteFetcher() {
            /**
             * Asks this machine.
             * @param address Where the file would be.
             * @param limit The most bytes it may have.
             * @return Its bytes.
             */

            @Override
            public byte[] fetch(URI address, int limit) throws IOException, InterruptedException {
                String path = address.getPath();

                return super.fetch(URI.create("http://127.0.0.1:" + port + path.substring(path.lastIndexOf('/'))), limit);
            }
        };
    }

    /**
     * @return The key line of its .pub file.
     */

    public String getKey() {
        return Base64.getEncoder().encodeToString(join(join(new byte[] {'E', 'd'}, keyId), HexFormat.of().parseHex(Ed25519Utils.toHex(pair.getPublic()))));
    }

    /**
     * Signs with another key from now on.
     */

    void changeKey() throws GeneralSecurityException {
        pair = Ed25519Utils.generate();
    }

    /**
     * @return The files by their names, which tests may change.
     */

    Map<String, byte[]> getFiles() {
        return files;
    }

    /**
     * @return The names asked for, in order.
     */

    List<String> getAsked() {
        return asked;
    }

    /**
     * Puts a map's file on the site.
     * @param name The map's name, whose first letter gives its age.
     * @return The map as the list names it.
     */

    public Map<String, Object> put(String name) {
        return put(name, MapFiles.create(43, name, 300));
    }

    /**
     * @param name The map's name.
     * @param content Its file.
     * @return The map as the list names it.
     */

    Map<String, Object> put(String name, byte[] content) {
        String id = name.toLowerCase();
        String asset = id + "-1.0.0-online.openrac-map";
        Map<String, Object> file = Map.of("asset", asset, "sha256", HashUtils.toHex(content), "size", content.length);

        files.put(asset, content);

        return Map.of("id", id, "repo", "https://github.com/kate/maps", "versions", List.of(Map.of("tag", id + "-v1.0.0", "released", "2026-12-0" + (9 - (name.charAt(0) - 'A')) + "T00:00:00Z", "maps", Map.of("online", file))));
    }

    /**
     * @return A planet that launchers install, as the list names it.
     */

    static Map<String, Object> planet() {
        Map<String, Object> file = Map.of("asset", "museum-1.0.0-pal.openrac-map", "sha256", "00", "size", 1);

        return Map.of("id", "museum", "versions", List.of(Map.of("released", "2026-12-20T00:00:00Z", "maps", Map.of("pal", file))));
    }

    /**
     * Signs a list and puts it on the site.
     * @param comment The trusted comment.
     * @param serial The list's number.
     * @param maps The maps in it.
     */

    @SafeVarargs
    final void publish(String comment, long serial, Map<String, Object>... maps) throws GeneralSecurityException {
        byte[] list = new Gson().toJson(Map.of("format", 1, "serial", serial, "expires", "2999-01-01T00:00:00Z", "mods", maps))
                .getBytes(StandardCharsets.UTF_8);
        byte[] proof = Ed25519Utils.sign(pair, MinisignKey.digest(list));
        byte[] seal = Ed25519Utils.sign(pair, join(proof, comment.getBytes(StandardCharsets.UTF_8)));
        String signature = "untrusted comment: x\n" + Base64.getEncoder().encodeToString(join(join(new byte[] {'E', 'D'}, keyId), proof))
                + "\ntrusted comment: " + comment + "\n" + Base64.getEncoder().encodeToString(seal) + "\n";

        files.put("maps.json", list);
        files.put("maps.json.minisig", signature.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Publishes a good list.
     * @param serial The list's number.
     * @param maps The maps in it.
     */

    @SafeVarargs
    public final void publish(long serial, Map<String, Object>... maps) throws GeneralSecurityException {
        publish(MapConstants.SITE_COMMENT + serial, serial, maps);
    }

    /**
     * @param first Some bytes.
     * @param second More bytes.
     * @return Both.
     */

    static byte[] join(byte[] first, byte[] second) {
        ByteArrayOutputStream both = new ByteArrayOutputStream();

        both.writeBytes(first);
        both.writeBytes(second);

        return both.toByteArray();
    }
}
