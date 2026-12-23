package com.openrac.server.game.modset;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.Deflater;

/**
 * Mod sets as the launcher uploads them.
 */

public final class ModSets {
    static final String SHA = "a".repeat(64);

    static final String MOD = "{\"id\":\"difficulty-mod\",\"version\":\"1.4.0\",\"kind\":\"gameplay\","
            + "\"source\":{\"url\":\"https://github.com/OpenRAC/rac1-mods\",\"path\":\"difficulty-mod\",\"tag\":\"difficulty-mod-v1.4.0\"},"
            + "\"sums\":\"" + SHA + "\",\"settings\":{\"enemy_count\":2,\"hard\":true,\"mode\":\"a\"}}";

    private ModSets() {}

    /**
     * @param text JSON text.
     * @return It compressed as the launcher does.
     */

    public static byte[] deflate(String text) {
        Deflater deflater = new Deflater();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[1024];

        deflater.setInput(text.getBytes(StandardCharsets.UTF_8));
        deflater.finish();

        while (!deflater.finished()) out.write(chunk, 0, deflater.deflate(chunk));

        deflater.end();

        return out.toByteArray();
    }

    /**
     * @param created The set's date.
     * @return A valid set.
     */

    static String create(String created) {
        return "{\"format\":1,\"name\":\"Ada's set\",\"created\":\"" + created + "\",\"game\":\"rac1\",\"discs\":[\"pal\",\"ntsc\"],"
                + "\"openrac\":\"0.10.1\",\"mods\":[" + MOD + "],\"extras\":[],\"manual\":[{\"id\":\"local-thing\",\"version\":\"1.0.0\",\"name\":\"Thing\"}],"
                + "\"packs\":[{\"id\":\"hd-pack\"}],\"digest\":\"3fa9\"}";
    }

    /**
     * @return A valid set.
     */

    public static String create() {
        return create("2026-10-31T12:00:00Z");
    }
}
