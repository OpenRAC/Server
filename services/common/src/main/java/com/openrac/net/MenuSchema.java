package com.openrac.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Matches port/mpui/description.cpp. Validate before a file can mask a working default. */

public final class MenuSchema {
    private static final Set<String> TABLES = Set.of("game_list", "staging", "scoreboard");
    private static final Set<String> CONTROLS = Set.of(
        "online_play:button:connect", "online_play:button:create", "online_play:button:find",
        "online_play:button:city", "online_play:button:stats", "online_play:button:tips",
        "online_play:list:players", "city_select:list:cities",
        "lobby:button:city", "lobby:edit:chat", "lobby:button:find", "lobby:button:create",
        "lobby:button:games", "lobby:button:players",
        "create_game:edit:name", "create_game:choice:map", "create_game:choice:mode",
        "create_game:choice:players", "create_game:choice:friends", "create_game:choice:clan",
        "create_game:choice:local", "create_game:choice:time", "create_game:button:options",
        "create_game:button:create", "player:button:join", "player:button:actions",
        "staging:button:start", "staging:button:details", "staging:list:players",
        "picker:choice:team", "picker:choice:skin", "chat:button:shift", "chat:button:caps",
        "chat:button:space", "chat:button:done", "chat:button:delete"
    );

    private MenuSchema() {}

    static void require(boolean valid, String field) {
        if (!valid) throw new JsonParseException("invalid or repeated " + field);
    }

    /** Gson's tree parser silently replaces duplicate members. Reject them like the client. */
    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        require(depth <= 12, "nesting");
        switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                reader.beginObject();
                JsonObject object = new JsonObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    require(!object.has(name), "object key");
                    object.add(name, read(reader, depth + 1));
                }
                reader.endObject();
                return object;
            }
            case BEGIN_ARRAY -> {
                reader.beginArray();
                JsonArray array = new JsonArray();
                while (reader.hasNext()) array.add(read(reader, depth + 1));
                reader.endArray();
                return array;
            }
            case NUMBER, BOOLEAN, STRING -> {
                return JsonParser.parseReader(reader);
            }
            default -> throw new JsonParseException("missing or null value");
        }
    }

    /**
     * @param text One UTF-8 menu document.
     * @return A bounded tree without duplicate keys.
     * @throws IOException If parsing fails.
     */

    public static JsonObject parse(String text) throws IOException {
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setStrictness(Strictness.STRICT);
            JsonElement root = read(reader, 0);
            require(root.isJsonObject() && reader.peek() == JsonToken.END_DOCUMENT, "description");
            return root.getAsJsonObject();
        }
    }

    /**
     * @param value Candidate object.
     * @param fields Permitted fields.
     * @return The validated object.
     */

    public static JsonObject object(JsonElement value, String... fields) {
        require(value != null && value.isJsonObject(), "object");
        JsonObject object = value.getAsJsonObject();
        Set<String> known = Set.of(fields);
        for (String key : object.keySet()) require(known.contains(key), identifier(key) ? "key " + key : "object keys");
        return object;
    }

    static JsonArray list(JsonElement value, int max) {
        if (value == null) return new JsonArray();
        require(value.isJsonArray() && value.getAsJsonArray().size() <= max, "list");
        return value.getAsJsonArray();
    }

    /**
     * @param value Candidate string.
     * @param max Encoded byte limit.
     * @return Validated display text.
     */

    public static String text(JsonElement value, int max) {
        if (value == null) return "";
        require(value.isJsonPrimitive() && value.getAsJsonPrimitive().isString(), "text");
        String text = value.getAsString();
        require(text.getBytes(StandardCharsets.UTF_8).length <= max
                && text.codePoints().noneMatch(c -> c < 32 || c == 127 || (c >= 0xD800 && c <= 0xDFFF)), "text");
        return text;
    }

    /**
     * @param name Local action identifier.
     * @return Whether it fits the native action namespace.
     */

    public static boolean identifier(String name) {
        return name != null && name.matches("[a-z0-9_]{1,24}");
    }

    static String id(JsonObject object, String key) {
        String name = text(object.get(key), 24);
        require(identifier(name), key);
        return name;
    }

    static int number(JsonElement value, int min, int max, int fallback) {
        if (value == null) return fallback;
        require(value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber(), "number");
        int n = value.getAsBigDecimal().intValueExact();
        require(n >= min && n <= max, "range");
        return n;
    }

    /** Only Tab order is configurable. No client addresses, actions, input or labels. */
    private static void navigation(JsonElement value) {
        require(value != null && value.isJsonObject() && !value.getAsJsonObject().isEmpty(), "navigation");
        for (Map.Entry<String, JsonElement> surface : value.getAsJsonObject().entrySet()) {
            Set<String> seen = new HashSet<>();
            require(identifier(surface.getKey()), "surface");
            for (JsonElement entry : list(surface.getValue(), 24)) {
                JsonObject control = object(entry, "kind", "key");
                String key = id(control, "key");
                String ref = surface.getKey() + ":" + id(control, "kind") + ":" + key;
                require(CONTROLS.contains(ref) && seen.add(key), "native control");
            }
            require(!seen.isEmpty(), "empty navigation");
        }
    }

    /**
     * Turns a description into one a client from before the server's own pages takes.
     * @param client A validated description.
     * @return The same one, or its texts and limits alone when it has pages of schema 3.
     */

    public static JsonObject basic(JsonObject client) {
        if (client.get("schema").getAsInt() < NetworkConstants.UI_PAGES) return client;

        JsonObject basic = new JsonObject();
        basic.addProperty("schema", NetworkConstants.UI_SCHEMA);
        for (String key : new String[]{"name", "revision", "limits", "text"})
            if (client.has(key)) basic.add(key, client.get(key));
        return basic;
    }

    /** Validate every schema and return the revision carried by DESCRIPTION. */
    public static int validate(JsonObject client) {
        int schema = number(client.get("schema"), NetworkConstants.UI_SCHEMA, NetworkConstants.UI_PAGES, 0);
        require(schema != 0, "schema");
        if (schema == NetworkConstants.UI_PAGES) {
            object(client, "schema", "name", "revision", "limits", "text", "screens", "show", "hide");
            PageSchema.validate(client);
        } else if (schema == 2) {
            object(client, "schema", "name", "revision", "limits", "text", "screens", "navigation");
            navigation(client.get("navigation"));
        } else object(client, "schema", "name", "revision", "limits", "text", "screens");
        text(client.get("name"), 40);
        if (client.has("limits")) {
            JsonObject limits = object(client.get("limits"), "max_players");
            number(limits.get("max_players"), 2, 24, 0);
        }
        if (client.has("text")) {
            JsonObject news = object(client.get("text"), "motd", "announcements");
            text(news.get("motd"), 512);
            for (JsonElement line : list(news.get("announcements"), 8)) text(line, 512);
        }
        if (schema == NetworkConstants.UI_PAGES) return number(client.get("revision"), 0, Integer.MAX_VALUE, 0);
        JsonArray screens = list(client.get("screens"), 16);
        Set<String> ids = new HashSet<>();
        for (JsonElement entry : screens) {
            JsonObject screen = object(entry, "id", "title", "rows", "columns", "items");
            require(ids.add(id(screen, "id")), "screen");
        }
        for (JsonElement entry : screens) screen(entry.getAsJsonObject(), ids);
        return number(client.get("revision"), 0, Integer.MAX_VALUE, 0);
    }

    private static void screen(JsonObject screen, Set<String> ids) {
        String name = id(screen, "id");
        boolean bound = TABLES.contains(name);
        int rows = number(screen.get("rows"), 0, 32, 0);
        text(screen.get("title"), 40);
        Set<String> allowed = switch (name) {
            case "game_list" -> Set.of("name", "players");
            case "staging" -> Set.of("name", "clan", "team", "skin", "ready");
            case "scoreboard" -> Set.of("name", "score", "kills", "deaths", "suicides", "team", "objective", "detail");
            default -> Set.of();
        };
        Set<String> fields = new HashSet<>();
        int width = 0;
        for (JsonElement entry : list(screen.get("columns"), 8)) {
            JsonObject column = object(entry, "field", "label", "width");
            String field = id(column, "field");
            require(allowed.contains(field) && fields.add(field), "column");
            text(column.get("label"), 32);
            int share = number(column.get("width"), 1, 100, 0);
            width += share;
            require(share > 0 && width <= 100, "width");
        }
        if (name.equals("scoreboard"))
            require(fields.containsAll(Set.of("score", "deaths", "objective", "detail")), "scoreboard");
        require(bound ? fields.contains("name") : rows == 0, "table fields");
        JsonArray items = list(screen.get("items"), 24);
        int tables = 0;
        for (JsonElement item : items) {
            require(item.isJsonObject(), "item");
            if (item(name, item.getAsJsonObject(), ids)) tables++;
        }
        require(!items.isEmpty() && tables == (bound ? 1 : 0), "table count");
    }

    /** The only game commands are the binding's own, on their original screen. */
    private static boolean item(String name, JsonObject item, Set<String> ids) {
        String kind = id(item, "kind");
        String action = text(item.get("action"), 48);
        if (kind.equals("table")) {
            object(item, "kind", "key", "action");
            String key = id(item, "key");
            require(switch (name) {
                case "game_list" -> key.equals("games") && action.equals("game:join");
                case "staging" -> key.equals("players") && action.equals("game:select");
                case "scoreboard" -> key.equals("scores") && action.isEmpty();
                default -> false;
            }, "table");
            return true;
        }
        if (kind.equals("text")) {
            object(item, "kind", "label", "key");
            text(item.get("label"), 512);
            String key = text(item.get("key"), 24);
            require(key.isEmpty() || (name.equals("staging") && key.equals("status")), "text field");
            return false;
        }
        require(!text(item.get("label"), 32).isEmpty(), "label");
        boolean server = action.startsWith("server:") && identifier(action.substring(7));
        if (kind.equals("choice")) {
            object(item, "kind", "label", "key", "choices", "value", "action");
            id(item, "key");
            JsonArray choices = list(item.get("choices"), 16);
            require(server && !choices.isEmpty(), "choice");
            for (JsonElement choice : choices) text(choice, 32);
            number(item.get("value"), 0, choices.size() - 1, 0);
        } else {
            require(kind.equals("button"), "control");
            object(item, "kind", "label", "action");
            require(server || (action.equals("back") && !TABLES.contains(name))
                    || (action.startsWith("open:") && ids.contains(action.substring(5)) && !TABLES.contains(action.substring(5)))
                    || (name.equals("game_list") && action.equals("game:create"))
                    || (name.equals("staging") && Set.of("game:ready", "game:start", "game:leave").contains(action)), "button");
        }
        return false;
    }
}
