package com.openrac.common.net.schema;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import com.openrac.common.system.constants.MenuConstants;

/**
 * A server's description of a game's menus. It matches port/mpui/description.cpp, so a file is
 * validated here before it can mask a working default.
 */

public final class MenuSchema {
    private static final String[] BASIC_FIELDS = { "name", "revision", "limits", "text" }; // What schemas 1 and 3 share.

    private MenuSchema() {}

    /**
     * Checks a description of any schema.
     * @param client The part of a menu file that clients receive.
     * @return The revision DESCRIPTION carries.
     */

    public static int validate(JsonObject client) {
        int schema = JsonFields.readNumber(client.get("schema"), MenuConstants.UI_SCHEMA, MenuConstants.UI_PAGES, 0);

        JsonFields.require(schema != 0, "schema");

        switch (schema) {
            case MenuConstants.UI_PAGES -> {
                JsonFields.readObject(client, "schema", "name", "revision", "limits", "text", "screens", "show", "hide");
                PageSchema.validate(client);
            }
            case MenuConstants.UI_NAVIGATION -> {
                JsonFields.readObject(client, "schema", "name", "revision", "limits", "text", "screens", "navigation");
                NavigationSchema.validate(client.get("navigation"));
            }
            default -> JsonFields.readObject(client, "schema", "name", "revision", "limits", "text", "screens");
        }

        validateBasics(client);

        // Schema 3's screens are the server's own pages, checked above.
        if (schema != MenuConstants.UI_PAGES) ScreenSchema.validate(client);

        return JsonFields.readNumber(client.get("revision"), 0, Integer.MAX_VALUE, 0);
    }

    /**
     * Checks the name, limits and texts every schema has.
     * @param client The description.
     */

    private static void validateBasics(JsonObject client) {
        JsonFields.readText(client.get("name"), MenuConstants.TITLE_BYTES);

        // Both blocks are optional.
        if (client.has("limits")) {
            JsonObject limits = JsonFields.readObject(client.get("limits"), "max_players");

            JsonFields.readNumber(limits.get("max_players"), MenuConstants.MIN_PLAYERS, MenuConstants.MAX_PLAYERS, 0);
        }

        // Without texts the game shows no news.
        if (client.has("text")) {
            JsonObject news = JsonFields.readObject(client.get("text"), "motd", "announcements");

            JsonFields.readText(news.get("motd"), MenuConstants.TEXT_BYTES);

            for (JsonElement line : JsonFields.readList(news.get("announcements"), MenuConstants.MAX_ANNOUNCEMENTS))
                JsonFields.readText(line, MenuConstants.TEXT_BYTES);
        }
    }

    /**
     * Turns a description into one a client from before the server's own pages takes.
     * @param client A validated description.
     * @return The same one, or its texts and limits alone when it has pages of schema 3.
     */

    public static JsonObject basic(JsonObject client) {
        // Every client reads the older schemas whole.
        if (client.get("schema").getAsInt() < MenuConstants.UI_PAGES) return client;

        JsonObject basic = new JsonObject();

        basic.addProperty("schema", MenuConstants.UI_SCHEMA);

        for (String field : BASIC_FIELDS) {
            // Absent fields stay absent.
            if (client.has(field)) basic.add(field, client.get(field));
        }

        return basic;
    }
}
