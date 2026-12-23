package com.openrac.server.game.modset;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * The checks every object of a mod set is made of: known keys only, and each value of the right
 * kind, length and pattern.
 */

final class JsonRules {
    static final Pattern HEX = Pattern.compile("[0-9a-f]+");

    private JsonRules() {}

    /**
     * Refuses any key the format does not have.
     * @param object The object.
     * @param allowed The keys it may have.
     * @param what What it is, for the error.
     * @throws InvalidModSetException If it has another key.
     */

    static void requireKeys(JsonObject object, Set<String> allowed, String what) throws InvalidModSetException {
        for (String key : object.keySet())
            // An unknown key could carry anything.
            if (!allowed.contains(key)) throw new InvalidModSetException(what + " key");
    }

    /**
     * Reads a value that has to be an object.
     * @param element A JSON value, or null.
     * @param what What it should be, for the error.
     * @return The value as an object.
     * @throws InvalidModSetException If it is not one.
     */

    static JsonObject requireObject(JsonElement element, String what) throws InvalidModSetException {
        // A missing part reads like one of the wrong kind.
        if (element == null || !element.isJsonObject()) throw new InvalidModSetException(what);

        return element.getAsJsonObject();
    }

    /**
     * Reads a list, which a set may leave out.
     * @param object The object holding the list.
     * @param key The list's key.
     * @param most The most items allowed.
     * @return The list, empty when it is left out.
     * @throws InvalidModSetException If it is no list, or too long.
     */

    static JsonArray requireList(JsonObject object, String key, int most) throws InvalidModSetException {
        JsonElement element = object.get(key);

        // The launcher leaves empty lists out.
        if (element == null) return new JsonArray();

        // The cap keeps one set from filling the store.
        if (!element.isJsonArray() || element.getAsJsonArray().size() > most) throw new InvalidModSetException(key);

        return element.getAsJsonArray();
    }

    /**
     * Checks a free text value.
     * @param object The object holding the text.
     * @param key The key.
     * @param most The longest it may be.
     * @param required Whether it must be there.
     * @throws InvalidModSetException If it breaks those rules, or holds an address.
     */

    static void requireText(JsonObject object, String key, int most, boolean required) throws InvalidModSetException {
        JsonElement element = object.get(key);

        // Optional keys may be missing, never malformed.
        if (element == null && !required) return;

        // Free text never holds an address: a code does not carry links.
        if (!isText(element) || element.getAsString().length() > most || element.getAsString().contains("://"))
            throw new InvalidModSetException(key);
    }

    /**
     * Checks a value that has to look a certain way.
     * @param object The object holding the text.
     * @param key The key.
     * @param pattern What it must look like.
     * @param most The longest it may be.
     * @param required Whether it must be there.
     * @throws InvalidModSetException If it breaks those rules.
     */

    static void requireMatch(JsonObject object, String key, Pattern pattern, int most, boolean required) throws InvalidModSetException {
        JsonElement element = object.get(key);

        // Optional keys may be missing, never malformed.
        if (element == null && !required) return;

        // A bounded pattern leaves no room for links or markup.
        if (!isText(element) || element.getAsString().length() > most || !pattern.matcher(element.getAsString()).matches())
            throw new InvalidModSetException(key);
    }

    /**
     * Checks an optional hash.
     * @param object The object holding the hash.
     * @param key The key.
     * @param length Its length in hex digits.
     * @return Whether it is there.
     * @throws InvalidModSetException If it is there and is no hash of that length.
     */

    static boolean requireHash(JsonObject object, String key, int length) throws InvalidModSetException {
        JsonElement element = object.get(key);

        // The caller decides what a missing hash means.
        if (element == null) return false;

        // A hash has exactly one length.
        if (!isText(element) || element.getAsString().length() != length || !HEX.matcher(element.getAsString()).matches())
            throw new InvalidModSetException(key);

        return true;
    }

    /**
     * @param element A JSON value, or null.
     * @return Whether it is a string.
     */

    static boolean isText(JsonElement element) {
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString();
    }
}
