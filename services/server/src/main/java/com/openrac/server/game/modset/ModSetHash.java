package com.openrac.server.game.modset;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import com.openrac.common.utils.HashUtils;

import java.util.Map;
import java.util.TreeMap;

/**
 * Names a mod set by its contents, so the same set always gets the same code.
 */

final class ModSetHash {
    private ModSetHash() {}

    /**
     * Hashes the set with its keys sorted and its date left out, the same set whenever it was made.
     * @param set The checked set.
     * @return The hash in lower-case hex.
     */

    static String of(JsonObject set) {
        JsonObject copy = set.deepCopy();

        copy.remove("created");

        return HashUtils.toHex(canonical(copy).toString());
    }

    /**
     * Copies a value with every object's keys in sorted order.
     * @param element The value.
     * @return The sorted copy.
     */

    private static JsonElement canonical(JsonElement element) {
        // A list keeps its order, which the launcher chose.
        if (element.isJsonArray()) {
            JsonArray list = new JsonArray();

            for (JsonElement item : element.getAsJsonArray()) list.add(canonical(item));

            return list;
        }

        // Numbers, strings and booleans have no keys to sort.
        if (!element.isJsonObject()) return element;

        JsonObject sorted = new JsonObject();

        for (Map.Entry<String, JsonElement> entry : new TreeMap<>(element.getAsJsonObject().asMap()).entrySet())
            sorted.add(entry.getKey(), canonical(entry.getValue()));

        return sorted;
    }
}
