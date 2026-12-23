package com.openrac.common.net.schema;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import com.openrac.common.system.constants.MenuConstants;

import java.util.HashSet;
import java.util.Set;

/**
 * The screens of schemas 1 and 2: the game's own tables, and simple screens beside them.
 */

final class ScreenSchema {
    private static final Set<String> SCORES = Set.of("score", "deaths", "objective", "detail"); // Columns a scoreboard cannot drop.
    private static final String STATUS_KEY = "status"; // Staging's line about who is ready.

    private ScreenSchema() {}

    /**
     * @param client A description of schema 1 or 2 whose keys are known.
     */

    static void validate(JsonObject client) {
        JsonArray screens = JsonFields.readList(client.get("screens"), MenuConstants.MAX_SCREENS);
        Set<String> ids = new HashSet<>();

        // Buttons may open a later screen, so every id is known first.
        for (JsonElement entry : screens) {
            JsonObject screen = JsonFields.readObject(entry, "id", "title", "rows", "columns", "items");

            JsonFields.require(ids.add(JsonFields.readIdentifier(screen, "id")), "screen");
        }

        for (JsonElement entry : screens) validateScreen(entry.getAsJsonObject(), ids);
    }

    /**
     * @param screen One screen.
     * @param ids Every screen's id.
     */

    private static void validateScreen(JsonObject screen, Set<String> ids) {
        BoundTable table = BoundTable.get(JsonFields.readIdentifier(screen, "id"));
        int rows = JsonFields.readNumber(screen.get("rows"), 0, MenuConstants.MAX_SCREEN_ROWS, 0);

        JsonFields.readText(screen.get("title"), MenuConstants.TITLE_BYTES);

        Set<String> fields = readColumns(screen, table);

        // The scoreboard's rows mean nothing without these.
        if (table == BoundTable.SCOREBOARD) JsonFields.require(fields.containsAll(SCORES), "scoreboard");

        // Only the game's own tables have rows and columns.
        JsonFields.require(table == null ? rows == 0 : fields.contains("name"), "table fields");

        validateItems(JsonFields.readList(screen.get("items"), MenuConstants.MAX_SCREEN_ITEMS), table, ids);
    }

    /**
     * @param screen One screen.
     * @param table The game's table on it, or null.
     * @return The fields its columns show.
     */

    private static Set<String> readColumns(JsonObject screen, BoundTable table) {
        Set<String> allowed = table == null ? Set.of() : table.getFields();
        Set<String> fields = new HashSet<>();
        int width = 0;

        for (JsonElement entry : JsonFields.readList(screen.get("columns"), MenuConstants.MAX_COLUMNS)) {
            JsonObject column = JsonFields.readObject(entry, "field", "label", "width");
            String field = JsonFields.readIdentifier(column, "field");

            JsonFields.require(allowed.contains(field) && fields.add(field), "column");
            JsonFields.readText(column.get("label"), MenuConstants.LABEL_BYTES);

            width = MenuParts.addWidth(column, width);
        }

        return fields;
    }

    /**
     * @param items The screen's items, at least one.
     * @param table The game's table, which must be among them, or null.
     * @param ids Every screen's id.
     */

    private static void validateItems(JsonArray items, BoundTable table, Set<String> ids) {
        int tables = 0;

        for (JsonElement entry : items) {
            JsonFields.require(entry.isJsonObject(), "item");

            JsonObject item = entry.getAsJsonObject();
            ItemKind kind = ItemKind.get(JsonFields.readIdentifier(item, "kind"));

            validateItem(kind, item, table, ids);

            // The game fills one table per screen.
            if (kind == ItemKind.TABLE) tables++;
        }

        JsonFields.require(!items.isEmpty() && tables == (table == null ? 0 : 1), "table count");
    }

    /**
     * @param kind What the item is, or null for an unknown kind.
     * @param item The item.
     * @param table The game's table on this screen, or null.
     * @param ids Every screen's id.
     */

    private static void validateItem(ItemKind kind, JsonObject item, BoundTable table, Set<String> ids) {
        String action = JsonFields.readText(item.get("action"), MenuConstants.ACTION_BYTES);

        switch (kind) {
            case TABLE -> {
                JsonFields.readObject(item, "kind", "key", "action");

                String key = JsonFields.readIdentifier(item, "key");

                JsonFields.require(table != null && table.isBoundTo(key, action), "table");
            }
            case TEXT -> validateText(item, table);
            case null, default -> validateControl(kind, item, action, table, ids);
        }
    }

    /**
     * @param item A line of text.
     * @param table The game's table on this screen, or null.
     */

    private static void validateText(JsonObject item, BoundTable table) {
        JsonFields.readObject(item, "kind", "label", "key");
        JsonFields.readText(item.get("label"), MenuConstants.TEXT_BYTES);

        String key = JsonFields.readText(item.get("key"), MenuConstants.IDENTIFIER_BYTES);

        JsonFields.require(key.isEmpty() || (table == BoundTable.STAGING && key.equals(STATUS_KEY)), "text field");
    }

    /**
     * The only game commands are the table's own, on their original screen.
     * @param kind What the control is, or null for an unknown kind.
     * @param item A choice or a button.
     * @param action What it does.
     * @param table The game's table on this screen, or null.
     * @param ids Every screen's id.
     */

    private static void validateControl(ItemKind kind, JsonObject item, String action, BoundTable table, Set<String> ids) {
        JsonFields.require(!JsonFields.readText(item.get("label"), MenuConstants.LABEL_BYTES).isEmpty(), "label");

        // A choice only ever tells the server.
        if (kind == ItemKind.CHOICE) {
            JsonFields.readObject(item, "kind", "label", "key", "choices", "value", "action");
            JsonFields.readIdentifier(item, "key");

            JsonArray choices = JsonFields.readList(item.get("choices"), MenuConstants.MAX_SCREEN_CHOICES);

            JsonFields.require(MenuParts.isServerAction(action) && !choices.isEmpty(), "choice");
            MenuParts.validateChoices(choices, item.get("value"));
            return;
        }

        JsonFields.require(kind == ItemKind.BUTTON, "control");
        JsonFields.readObject(item, "kind", "label", "action");
        JsonFields.require(MenuParts.isServerAction(action) || isLocalAction(action, table, ids), "button");
    }

    /**
     * @param action A button's action.
     * @param table The game's table on this screen, or null.
     * @param ids Every screen's id.
     * @return Whether the game does it by itself.
     */

    private static boolean isLocalAction(String action, BoundTable table, Set<String> ids) {
        // A server's own screen has nothing but a way back.
        if (table == null && action.equals(MenuParts.BACK)) return true;

        // The table's screens take the commands the game gave them.
        if (table != null && table.getCommands().contains(action)) return true;

        String opened = MenuParts.getOpened(action, ids);

        // The game opens its own screens itself.
        return opened != null && BoundTable.get(opened) == null;
    }
}
