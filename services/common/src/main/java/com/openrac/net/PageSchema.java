package com.openrac.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** The server's own pages, schema 3. Matches port/mpui/description.cpp's reader of them. */

final class PageSchema {
    private static final Set<String> BOUND = Set.of("game_list", "staging", "scoreboard");
    private static final Set<String> PLACES = Set.of("online", "find", "create", "lobby", "staging", "results");
    private static final Set<String> HIDEABLE = Set.of("quick_match", "find", "create", "lobby", "clan", "stats");
    private static final Set<String> GAME = Set.of("quick_match", "find", "create", "lobby", "friends", "clan",
            "stats", "servers", "settings", "ready", "start", "leave");
    private static final int MOST_NUMBER = 1_000_000;

    private PageSchema() {}

    /** @param client A description of schema 3 whose keys are known. */

    static void validate(JsonObject client) {
        names(client, "hide", HIDEABLE);
        JsonArray screens = MenuSchema.list(client.get("screens"), 16);
        Set<String> ids = new HashSet<>();
        for (JsonElement entry : screens) {
            JsonObject page = MenuSchema.object(entry, "id", "title", "help", "on", "items");
            String id = MenuSchema.id(page, "id");
            MenuSchema.require(!BOUND.contains(id) && ids.add(id), "page");
        }

        Map<String, Integer> offered = new HashMap<>();
        for (JsonElement entry : screens) {
            JsonObject page = entry.getAsJsonObject();
            in("page " + page.get("id").getAsString(), () -> {
                MenuSchema.require(!MenuSchema.text(page.get("title"), 40).isEmpty(), "title");
                MenuSchema.text(page.get("help"), 160);
                for (String place : names(page, "on", PLACES)) offered.merge(place, 1, Integer::sum);
                items(MenuSchema.list(page.get("items"), 64), ids);
            });
        }
        // The online menu has room for three commands more, the other screens for one.
        offered.forEach((place, count) -> MenuSchema.require(count <= (place.equals("online") ? 3 : 1), "page on " + place));
        String show = MenuSchema.text(client.get("show"), 24);
        MenuSchema.require(show.isEmpty() || ids.contains(show), "show");
    }

    /** Checks a part, and says where it is when it breaks the schema. */

    private static void in(String place, Runnable check) {
        try {
            check.run();
        } catch (JsonParseException exception) {
            throw new JsonParseException(place + ": " + exception.getMessage());
        }
    }

    private static Set<String> names(JsonObject object, String key, Set<String> allowed) {
        Set<String> names = new HashSet<>();
        for (JsonElement entry : MenuSchema.list(object.get(key), allowed.size())) {
            String name = MenuSchema.text(entry, 24);
            MenuSchema.require(allowed.contains(name) && names.add(name), key);
        }
        return names;
    }

    private static void items(JsonArray items, Set<String> ids) {
        Set<String> keys = new HashSet<>();
        MenuSchema.require(!items.isEmpty(), "items");
        int number = 0;
        for (JsonElement entry : items) in("item " + ++number, () -> item(entry, keys, ids));
    }

    private static void item(JsonElement entry, Set<String> keys, Set<String> ids) {
        MenuSchema.require(entry.isJsonObject(), "item");
        JsonObject item = entry.getAsJsonObject();
        String kind = MenuSchema.id(item, "kind");
        switch (kind) {
            case "text" -> text(item);
            case "table" -> table(item);
            case "button" -> button(item, ids);
            default -> {
                control(kind, item);
                // What the player set is kept by the key.
                MenuSchema.require(keys.add(MenuSchema.id(item, "key")), "key");
            }
        }
    }

    private static void text(JsonObject item) {
        MenuSchema.object(item, "kind", "label", "look", "align", "colour");
        MenuSchema.require(item.has("label"), "label");
        MenuSchema.text(item.get("label"), 512);
        MenuSchema.require(Set.of("", "body", "heading", "small").contains(MenuSchema.text(item.get("look"), 24)), "look");
        align(item);
        MenuSchema.require(MenuSchema.text(item.get("colour"), 7).matches("|#[0-9a-fA-F]{6}"), "colour");
    }

    private static void align(JsonObject object) {
        MenuSchema.require(Set.of("", "left", "centre", "center", "right").contains(MenuSchema.text(object.get("align"), 24)), "align");
    }

    private static void table(JsonObject item) {
        MenuSchema.object(item, "kind", "columns", "rows", "action");
        String action = MenuSchema.text(item.get("action"), 48);
        MenuSchema.require(action.isEmpty() || server(action), "table action");
        JsonArray columns = MenuSchema.list(item.get("columns"), 8);
        int width = 0;
        for (JsonElement entry : columns) {
            JsonObject column = MenuSchema.object(entry, "label", "width", "align");
            MenuSchema.text(column.get("label"), 32);
            align(column);
            int share = MenuSchema.number(column.get("width"), 1, 100, 0);
            width += share;
            MenuSchema.require(share > 0 && width <= 100, "width");
        }
        MenuSchema.require(!columns.isEmpty(), "columns");
        for (JsonElement entry : MenuSchema.list(item.get("rows"), 64)) {
            JsonArray cells = MenuSchema.list(entry, 8);
            MenuSchema.require(cells.size() == columns.size(), "row");
            for (JsonElement cell : cells) MenuSchema.text(cell, 64);
        }
    }

    /** The label, the help and the action every control has. */

    private static String action(JsonObject item) {
        MenuSchema.require(!MenuSchema.text(item.get("label"), 32).isEmpty(), "label");
        MenuSchema.text(item.get("help"), 160);
        return MenuSchema.text(item.get("action"), 48);
    }

    private static boolean server(String action) {
        return action.startsWith("server:") && MenuSchema.identifier(action.substring(7));
    }

    private static void button(JsonObject item, Set<String> ids) {
        MenuSchema.object(item, "kind", "label", "action", "help");
        String action = action(item);
        MenuSchema.require(server(action) || action.equals("back")
                || action.startsWith("open:") && ids.contains(action.substring(5))
                || action.startsWith("game:") && GAME.contains(action.substring(5)), "button");
    }

    private static void control(String kind, JsonObject item) {
        MenuSchema.require(server(action(item)), "control action");
        switch (kind) {
            case "choice" -> {
                MenuSchema.object(item, "kind", "label", "action", "help", "key", "choices", "value");
                JsonArray choices = MenuSchema.list(item.get("choices"), 32);
                MenuSchema.require(!choices.isEmpty(), "choices");
                for (JsonElement choice : choices) MenuSchema.text(choice, 32);
                MenuSchema.number(item.get("value"), 0, choices.size() - 1, 0);
            }
            case "toggle" -> {
                MenuSchema.object(item, "kind", "label", "action", "help", "key", "value");
                MenuSchema.number(item.get("value"), 0, 1, 0);
            }
            case "number" -> {
                MenuSchema.object(item, "kind", "label", "action", "help", "key", "low", "high", "step", "value");
                int low = MenuSchema.number(item.get("low"), -MOST_NUMBER, MOST_NUMBER, 0);
                int high = MenuSchema.number(item.get("high"), -MOST_NUMBER, MOST_NUMBER, 100);
                MenuSchema.require(high > low, "number");
                MenuSchema.number(item.get("step"), 1, high - low, 1);
                MenuSchema.number(item.get("value"), low, high, low);
            }
            case "input" -> {
                MenuSchema.object(item, "kind", "label", "action", "help", "key", "text", "most");
                MenuSchema.text(item.get("text"), 200);
                MenuSchema.number(item.get("most"), 1, 200, 32);
            }
            default -> MenuSchema.require(false, "item kind");
        }
    }
}
