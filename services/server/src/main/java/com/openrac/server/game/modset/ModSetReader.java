package com.openrac.server.game.modset;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import com.openrac.server.system.constants.ModSetConstants;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Turns the bytes a launcher sent back into the mod set's JSON object, within the size limits.
 */

final class ModSetReader {
    private ModSetReader() {}

    /**
     * Inflates and parses a mod set.
     * @param body The compressed set, as the launcher sent it.
     * @return The set's object, its schema not yet checked.
     * @throws InvalidModSetException If the set is damaged or too large.
     */

    static JsonObject read(byte[] body) throws InvalidModSetException {
        return parse(inflate(body));
    }

    /**
     * Inflates at most the largest set allowed, so a small body cannot expand without bound.
     * @param body The compressed bytes.
     * @return The JSON text.
     * @throws InvalidModSetException If the bytes are not zlib data or expand too far.
     */

    private static String inflate(byte[] body) throws InvalidModSetException {
        Inflater inflater = new Inflater();
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];

        inflater.setInput(body);

        try {
            while (!inflater.finished()) {
                int count = inflater.inflate(chunk);

                // Truncated input never finishes, and it never produces output either.
                if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw new InvalidModSetException("cut short");

                text.write(chunk, 0, count);

                // The cap holds whatever the compressed size was.
                if (text.size() > ModSetConstants.MODSET_MAX_JSON_BYTES) throw new InvalidModSetException("too large");
            }
        } catch (DataFormatException exception) {
            throw new InvalidModSetException("not compressed");
        } finally {
            inflater.end();
        }

        return text.toString(StandardCharsets.UTF_8);
    }

    /**
     * Reads the JSON strictly: the parser's lenient default takes things the launcher would not.
     * @param text The JSON text.
     * @return The set's object.
     * @throws InvalidModSetException If the text is not one JSON object.
     */

    private static JsonObject parse(String text) throws InvalidModSetException {
        try {
            JsonReader reader = new JsonReader(new StringReader(text));

            reader.setStrictness(Strictness.STRICT);

            JsonElement element = JsonParser.parseReader(reader);

            // A set is one object at its top, with nothing after it.
            if (!element.isJsonObject() || reader.peek() != JsonToken.END_DOCUMENT) throw new InvalidModSetException("not an object");

            return element.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException | IOException exception) {
            throw new InvalidModSetException("not JSON");
        }
    }
}
