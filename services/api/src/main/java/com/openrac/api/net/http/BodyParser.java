package com.openrac.api.net.http;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import com.openrac.api.system.constants.HttpConstants;

import java.io.IOException;
import java.io.StringReader;
import java.util.Set;

/**
 * Decodes a body strictly: no duplicates, trailing data, implicit coercions or nesting beyond the
 * fields a route declared.
 */

final class BodyParser {
    private static final String FIELD_NAME = "[a-zA-Z]{1,32}";

    private final JsonReader reader;
    private final Set<String> structures;

    /**
     * @param content The body.
     * @param structures The fields that may hold a list or an object.
     */

    private BodyParser(String content, Set<String> structures) {
        reader = new JsonReader(new StringReader(content));
        reader.setStrictness(Strictness.STRICT);
        this.structures = structures;
    }

    /**
     * @param content The body, empty for none.
     * @param structures The fields that may hold a list or an object.
     * @return Its fields.
     */

    static JsonObject parse(String content, Set<String> structures) {
        // Reads have no body, and a change may omit an empty one.
        if (content.isEmpty()) return new JsonObject();

        try {
            BodyParser parser = new BodyParser(content, structures);
            JsonObject body = parser.readObject(true);
            // One document per request.
            if (parser.reader.peek() != JsonToken.END_DOCUMENT) throw ApiException.invalid();

            return body;
        } catch (IOException malformed) {
            throw ApiException.malformed();
        }
    }

    /**
     * @param nestable Whether its fields may hold a declared list or object.
     * @return The object at the reader.
     */

    private JsonObject readObject(boolean nestable) throws IOException {
        JsonObject object = new JsonObject();
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            // Two values for one field could pass different checks.
            if (object.has(name) || !name.matches(FIELD_NAME)) throw ApiException.invalid();

            readField(object, name, nestable && structures.contains(name));
        }
        reader.endObject();
        return object;
    }

    /**
     * Reads one value into its object.
     * @param object The object being read.
     * @param name The field's name.
     * @param structured Whether it may hold a list or an object.
     */

    private void readField(JsonObject object, String name, boolean structured) throws IOException {
        switch (reader.peek()) {
            case STRING -> object.addProperty(name, reader.nextString());
            case BOOLEAN -> object.addProperty(name, reader.nextBoolean());
            case NUMBER -> object.addProperty(name, Long.parseLong(reader.nextString()));
            case BEGIN_ARRAY -> {
                // Only declared fields may hold a list.
                if (!structured) throw ApiException.invalid();

                object.add(name, readTexts());
            }
            case BEGIN_OBJECT -> {
                // Only declared fields may nest, and only once.
                if (!structured) throw ApiException.invalid();

                object.add(name, readObject(false));
            }
            default -> throw ApiException.invalid();
        }
    }

    /**
     * @return The flat list of distinct strings at the reader.
     */

    private JsonArray readTexts() throws IOException {
        JsonArray texts = new JsonArray();
        reader.beginArray();
        while (reader.hasNext()) {
            // Limit both request work and future policy fanout.
            if (texts.size() >= HttpConstants.MAX_LIST_ITEMS || reader.peek() != JsonToken.STRING) throw ApiException.invalid();

            String text = reader.nextString();
            // A repeated entry is a caller's mistake.
            if (texts.contains(new JsonPrimitive(text))) throw ApiException.invalid();

            texts.add(text);
        }
        reader.endArray();
        return texts;
    }
}
