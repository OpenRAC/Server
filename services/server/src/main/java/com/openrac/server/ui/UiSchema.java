package com.openrac.server.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import com.openrac.net.MenuSchema;
import com.openrac.server.Constants;

import java.util.HashMap;
import java.util.Map;

/** The private action dictionary never enters the public menu schema. */

final class UiSchema {
    private UiSchema() {}

    /**
     * Reads the notices of a description's server block.
     * @param server The block, or null.
     * @return The notices by action key.
     */

    static Map<String, String> readNotices(JsonElement server) {
        Map<String, String> notices = new HashMap<>();

        // A description without a server block answers no action.
        if (server == null) return notices;

        JsonObject block = MenuSchema.object(server, "notices");
        if (!block.has("notices")) return notices;
        if (!block.get("notices").isJsonObject()) throw new JsonParseException("invalid notices");

        for (Map.Entry<String, JsonElement> entry : block.getAsJsonObject("notices").entrySet()) {
            if (!MenuSchema.identifier(entry.getKey())) throw new JsonParseException("invalid notice key");
            notices.put(entry.getKey(), MenuSchema.text(entry.getValue(), Constants.MAX_CHAT_LENGTH));
        }
        return notices;
    }
}
