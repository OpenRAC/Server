package com.openrac.server.game.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import com.openrac.common.net.packets.out.UiPacket;
import com.openrac.common.net.schema.JsonFields;
import com.openrac.common.net.schema.MenuSchema;
import com.openrac.common.system.constants.MenuConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.system.constants.ChatConstants;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * The screens of one game's multiplayer menus, checked and encoded. Its notices answer the actions
 * players choose, and never leave the server.
 * @param revision The host's number for this description.
 * @param json The client part, UTF-8 JSON.
 * @param basic The same for a client from before the server's own pages.
 * @param notices The lines sent back, by action key.
 */

public record UiDescription(int revision, byte[] json, byte[] basic, Map<String, String> notices) {
    /**
     * Reads a description file: its client part, and a "server" block with the notices.
     * @param text The file's JSON.
     * @param source The file's name, for the log.
     * @return The description, or null when it is invalid.
     */

    public static UiDescription parse(String text, String source) {
        try {
            JsonObject client = JsonFields.parse(text);
            JsonElement server = client.remove("server");

            return create(client, readNotices(server));
        } catch (IOException | JsonParseException | IllegalStateException | ArithmeticException | NumberFormatException exception) {
            Log.error("UI drop=invalid-description file=" + source + " " + exception.getMessage());
            return null;
        }
    }

    /**
     * Checks a description's client part and encodes it. One that breaks the schema or the wire
     * limit throws.
     * @param client The client part.
     * @param notices The lines answering its actions.
     * @return The description.
     */

    public static UiDescription create(JsonObject client, Map<String, String> notices) {
        int revision = MenuSchema.validate(client);
        byte[] json = encode(client);

        // Clients refuse larger descriptions whole.
        if (json.length > MenuConstants.MAX_UI_LENGTH) throw new JsonParseException(json.length + " bytes, over " + MenuConstants.MAX_UI_LENGTH);

        return new UiDescription(revision, json, encode(MenuSchema.basic(client)), notices);
    }

    /**
     * Reads the lines that answer the actions.
     * @param server The description's server block, or null.
     * @return The lines, by action key.
     */

    private static Map<String, String> readNotices(JsonElement server) {
        Map<String, String> notices = new HashMap<>();

        // A description without a server block answers no action.
        if (server == null) return notices;

        JsonObject block = JsonFields.readObject(server, "notices");

        // Not every host answers actions with a notice.
        if (!block.has("notices")) return notices;
        // A list or a text here is a mistake in the file.
        if (!block.get("notices").isJsonObject()) throw new JsonParseException("invalid notices");

        for (Map.Entry<String, JsonElement> entry : block.getAsJsonObject("notices").entrySet()) {
            // No client could ever send that key.
            if (!JsonFields.isIdentifier(entry.getKey())) throw new JsonParseException("invalid notice key");

            notices.put(entry.getKey(), JsonFields.readText(entry.getValue(), ChatConstants.MAX_CHAT_LENGTH));
        }

        return notices;
    }

    /**
     * @param object A JSON object.
     * @return It in UTF-8.
     */

    private static byte[] encode(JsonObject object) {
        return object.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Puts the description in a packet.
     * @param schema The newest description schema the client reads.
     * @return The packet.
     */

    public UiPacket createPacket(int schema) {
        return new UiPacket(revision, schema >= MenuConstants.UI_PAGES ? json : basic);
    }
}
