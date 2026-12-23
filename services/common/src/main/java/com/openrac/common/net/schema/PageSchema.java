package com.openrac.common.net.schema;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import com.openrac.common.system.constants.MenuConstants;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The server's own pages, schema 3. It matches port/mpui/description.cpp's reader of them.
 */

final class PageSchema {
    private static final String ONLINE = "online"; // The one place with room for several pages.
    private static final Set<String> PLACES = Set.of(ONLINE, "find", "create", "lobby", "staging", "results");
    private static final Set<String> HIDEABLE = Set.of("quick_match", "find", "create", "lobby", "clan", "stats");

    private PageSchema() {}

    /**
     * @param client A description of schema 3 whose keys are known.
     */

    static void validate(JsonObject client) {
        readNames(client, "hide", HIDEABLE);

        JsonArray pages = JsonFields.readList(client.get("screens"), MenuConstants.MAX_SCREENS);
        Set<String> ids = readIds(pages);
        Map<String, Integer> offered = new HashMap<>();

        for (JsonElement entry : pages) {
            JsonObject page = entry.getAsJsonObject();

            within("page " + page.get("id").getAsString(), () -> validatePage(page, ids, offered));
        }

        offered.forEach((place, count) -> JsonFields.require(count <= getRoom(place), "page on " + place));

        String shown = JsonFields.readText(client.get("show"), MenuConstants.IDENTIFIER_BYTES);

        JsonFields.require(shown.isEmpty() || ids.contains(shown), "show");
    }

    /**
     * Buttons may open a later page, so every id is known before any page is checked.
     * @param pages The description's pages.
     * @return Their ids.
     */

    private static Set<String> readIds(JsonArray pages) {
        Set<String> ids = new HashSet<>();

        for (JsonElement entry : pages) {
            JsonObject page = JsonFields.readObject(entry, "id", "title", "help", "on", "items");
            String id = JsonFields.readIdentifier(page, "id");

            JsonFields.require(BoundTable.get(id) == null && ids.add(id), "page");
        }

        return ids;
    }

    /**
     * @param page One page.
     * @param ids Every page's id.
     * @param offered How many pages each place offers so far.
     */

    private static void validatePage(JsonObject page, Set<String> ids, Map<String, Integer> offered) {
        JsonFields.require(!JsonFields.readText(page.get("title"), MenuConstants.TITLE_BYTES).isEmpty(), "title");
        JsonFields.readText(page.get("help"), MenuConstants.HELP_BYTES);

        for (String place : readNames(page, "on", PLACES)) offered.merge(place, 1, Integer::sum);

        JsonArray items = JsonFields.readList(page.get("items"), MenuConstants.MAX_PAGE_ITEMS);
        Set<String> keys = new HashSet<>();
        int number = 0;

        JsonFields.require(!items.isEmpty(), "items");

        for (JsonElement entry : items) within("item " + ++number, () -> PageItemSchema.validate(entry, keys, ids));
    }

    /**
     * Checks a part, and says where it is when it breaks the schema.
     * @param place The part's name.
     * @param check The check to run.
     */

    private static void within(String place, Runnable check) {
        try {
            check.run();
        } catch (JsonParseException exception) {
            throw new JsonParseException(place + ": " + exception.getMessage());
        }
    }

    /**
     * @param object The object that holds the list.
     * @param key The list's key.
     * @param allowed The names it may hold.
     * @return Its names, each once.
     */

    private static Set<String> readNames(JsonObject object, String key, Set<String> allowed) {
        Set<String> names = new HashSet<>();

        for (JsonElement entry : JsonFields.readList(object.get(key), allowed.size())) {
            String name = JsonFields.readText(entry, MenuConstants.IDENTIFIER_BYTES);

            JsonFields.require(allowed.contains(name) && names.add(name), key);
        }

        return names;
    }

    /**
     * @param place A native screen that offers pages.
     * @return How many commands it has room for.
     */

    private static int getRoom(String place) {
        // The online menu has room for more commands than other screens.
        return place.equals(ONLINE) ? MenuConstants.ONLINE_PAGES : MenuConstants.PLACE_PAGES;
    }
}
