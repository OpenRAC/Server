package com.openrac.common.net.schema;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import com.openrac.common.system.constants.MenuConstants;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * Reads bounded JSON documents as strictly as the clients do. Every check that fails throws a
 * {@link JsonParseException} naming the field.
 */

public final class JsonFields {

    private JsonFields() {}

    /**
     * Refuses a document that breaks a rule.
     * @param valid Whether the rule holds.
     * @param field The field it is about.
     */

    static void require(boolean valid, String field) {
        if (!valid) throw new JsonParseException("invalid or repeated " + field);
    }

    /**
     * @param text One UTF-8 menu document.
     * @return A bounded tree without duplicate keys.
     * @throws IOException If parsing fails.
     */

    public static JsonObject parse(String text) throws IOException {
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setStrictness(Strictness.STRICT);

            JsonElement root = readElement(reader, 0);

            require(root.isJsonObject() && reader.peek() == JsonToken.END_DOCUMENT, "description");

            return root.getAsJsonObject();
        }
    }

    /**
     * Gson's tree parser silently replaces duplicate members. Reject them like the client.
     * @param reader The document, at a value.
     * @param depth How many objects and lists the value is inside.
     * @return The value.
     */

    private static JsonElement readElement(JsonReader reader, int depth) throws IOException {
        require(depth <= MenuConstants.MAX_NESTING, "nesting");

        return switch (reader.peek()) {
            case BEGIN_OBJECT -> readMembers(reader, depth);
            case BEGIN_ARRAY -> readElements(reader, depth);
            case NUMBER, BOOLEAN, STRING -> JsonParser.parseReader(reader);
            default -> throw new JsonParseException("missing or null value");
        };
    }

    /**
     * @param reader The document, at an object.
     * @param depth How many objects and lists the object is inside.
     * @return The object, each of its keys once.
     */

    private static JsonObject readMembers(JsonReader reader, int depth) throws IOException {
        JsonObject object = new JsonObject();

        reader.beginObject();

        while (reader.hasNext()) {
            String name = reader.nextName();

            require(!object.has(name), "object key");
            object.add(name, readElement(reader, depth + 1));
        }

        reader.endObject();

        return object;
    }

    /**
     * @param reader The document, at a list.
     * @param depth How many objects and lists the list is inside.
     * @return The list.
     */

    private static JsonArray readElements(JsonReader reader, int depth) throws IOException {
        JsonArray array = new JsonArray();

        reader.beginArray();

        while (reader.hasNext()) array.add(readElement(reader, depth + 1));

        reader.endArray();

        return array;
    }

    /**
     * @param value Candidate object.
     * @param fields Permitted fields.
     * @return The validated object.
     */

    public static JsonObject readObject(JsonElement value, String... fields) {
        require(value != null && value.isJsonObject(), "object");

        JsonObject object = value.getAsJsonObject();
        Set<String> known = Set.of(fields);

        // An unknown key is only named when it is safe to print.
        for (String key : object.keySet()) require(known.contains(key), isIdentifier(key) ? "key " + key : "object keys");

        return object;
    }

    /**
     * @param value Candidate list, null for an absent one.
     * @param limit The most entries it may have.
     * @return The list, empty when absent.
     */

    static JsonArray readList(JsonElement value, int limit) {
        // Every list is optional.
        if (value == null) return new JsonArray();

        require(value.isJsonArray() && value.getAsJsonArray().size() <= limit, "list");

        return value.getAsJsonArray();
    }

    /**
     * @param value Candidate string.
     * @param limit Encoded byte limit.
     * @return Validated display text.
     */

    public static String readText(JsonElement value, int limit) {
        // Every text is optional.
        if (value == null) return "";

        require(value.isJsonPrimitive() && value.getAsJsonPrimitive().isString(), "text");

        String text = value.getAsString();

        require(text.getBytes(StandardCharsets.UTF_8).length <= limit
                && text.codePoints().noneMatch(point -> point < 32 || point == 127 || (point >= 0xD800 && point <= 0xDFFF)), "text");

        return text;
    }

    /**
     * @param object The object that holds the key.
     * @param key The field, which may not be absent.
     * @return Its name.
     */

    static String readIdentifier(JsonObject object, String key) {
        String name = readText(object.get(key), MenuConstants.IDENTIFIER_BYTES);

        require(isIdentifier(name), key);

        return name;
    }

    /**
     * @param value Candidate integer.
     * @param min The least it may be.
     * @param max The most it may be.
     * @param fallback What an absent one means.
     * @return The integer.
     */

    static int readNumber(JsonElement value, int min, int max, int fallback) {
        // Every number is optional.
        if (value == null) return fallback;

        require(value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber(), "number");

        int number = value.getAsBigDecimal().intValueExact();

        require(number >= min && number <= max, "range");

        return number;
    }

    /**
     * @param name Candidate name.
     * @return Whether it is 1 to 24 lower-case letters, digits or underscores.
     */

    public static boolean isIdentifier(String name) {
        return name != null && name.matches("[a-z0-9_]{1,24}");
    }
}
