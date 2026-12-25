package com.openrac.server.game.maps;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import com.openrac.server.system.constants.MapConstants;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The newest version of an online planet on openrac.dev/mods, as the signed list names it.
 * @param id The map's id, the last part of its page's address.
 * @param updated When this version came out, in ISO UTC.
 * @param address The file in the release of its maker's repository.
 * @param digest The file's SHA-256.
 * @param size The file's size in bytes.
 */

public record SiteMap(String id, String updated, URI address, byte[] digest, int size) {
    private static final Pattern repositories = Pattern.compile("https://(github\\.com|git\\.openrac\\.dev)/[\\w.-]+/[\\w.-]+");
    private static final Pattern names = Pattern.compile("[\\w.-]+"); // Of tags and files.

    /**
     * Reads a list whose signature was checked. It has all planets; those that launchers install are
     * passed over.
     * @param list The list.
     * @return Its online planets, the newest first. A list of another shape throws a RuntimeException.
     */

    public static List<SiteMap> read(JsonObject list) {
        // A later format can mean anything.
        if (list.get("format").getAsInt() != MapConstants.SITE_FORMAT) throw new IllegalStateException("a newer format; update the server");

        List<SiteMap> maps = new ArrayList<>();

        for (JsonElement element : list.getAsJsonArray("mods")) {
            JsonObject map = element.getAsJsonObject();

            // The newest version is the first, with one file for every disc.
            JsonObject version = map.getAsJsonArray("versions").get(0).getAsJsonObject();
            JsonObject file = version.getAsJsonObject("maps").getAsJsonObject("online");

            // One that launchers install.
            if (file == null) continue;

            String repository = map.get("repo").getAsString();
            String tag = version.get("tag").getAsString();
            String asset = file.get("asset").getAsString();

            // They become an address.
            if (!repositories.matcher(repository).matches() || !names.matcher(tag).matches() || !names.matcher(asset).matches())
                throw new IllegalStateException("a bad address");

            maps.add(new SiteMap(map.get("id").getAsString(), version.get("released").getAsString(),
                    URI.create(repository + "/releases/download/" + tag + "/" + asset),
                    HexFormat.of().parseHex(file.get("sha256").getAsString()), file.get("size").getAsInt()));
        }

        maps.sort(Comparator.comparing(SiteMap::updated).reversed().thenComparing(SiteMap::id));

        return maps;
    }
}
