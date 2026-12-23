package com.openrac.common.net.schema;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import com.openrac.common.system.constants.MenuConstants;

import java.util.Set;

/**
 * The items on a page of schema 3: texts, tables, buttons and the controls a player sets.
 */

final class PageItemSchema {
    private static final Set<String> COMMANDS = Set.of("game:quick_match", "game:find", "game:create", "game:lobby", "game:friends", "game:clan",
            "game:stats", "game:servers", "game:settings", "game:ready", "game:start", "game:leave");
    private static final Set<String> LOOKS = Set.of("", "body", "heading", "small");
    private static final Set<String> ALIGNMENTS = Set.of("", "left", "centre", "center", "right");
    private static final String COLOUR = "|#[0-9a-fA-F]{6}";

    private PageItemSchema() {}

    /**
     * @param entry One item.
     * @param keys The keys of the page's controls so far.
     * @param ids Every page's id.
     */

    static void validate(JsonElement entry, Set<String> keys, Set<String> ids) {
        JsonFields.require(entry.isJsonObject(), "item");

        JsonObject item = entry.getAsJsonObject();
        ItemKind kind = ItemKind.get(JsonFields.readIdentifier(item, "kind"));

        switch (kind) {
            case TEXT -> validateText(item);
            case TABLE -> validateTable(item);
            case BUTTON -> validateButton(item, ids);
            case null, default -> {
                validateControl(kind, item);
                // What the player set is kept by the key.
                JsonFields.require(keys.add(JsonFields.readIdentifier(item, "key")), "key");
            }
        }
    }

    /**
     * @param item A line of text.
     */

    private static void validateText(JsonObject item) {
        JsonFields.readObject(item, "kind", "label", "look", "align", "colour");
        JsonFields.require(item.has("label"), "label");
        JsonFields.readText(item.get("label"), MenuConstants.TEXT_BYTES);
        JsonFields.require(LOOKS.contains(JsonFields.readText(item.get("look"), MenuConstants.IDENTIFIER_BYTES)), "look");
        validateAlignment(item);
        JsonFields.require(JsonFields.readText(item.get("colour"), MenuConstants.COLOUR_BYTES).matches(COLOUR), "colour");
    }

    /**
     * @param item A table the server fills.
     */

    private static void validateTable(JsonObject item) {
        JsonFields.readObject(item, "kind", "columns", "rows", "action");

        String action = JsonFields.readText(item.get("action"), MenuConstants.ACTION_BYTES);

        JsonFields.require(action.isEmpty() || MenuParts.isServerAction(action), "table action");

        JsonArray columns = JsonFields.readList(item.get("columns"), MenuConstants.MAX_COLUMNS);
        int width = 0;

        for (JsonElement entry : columns) {
            JsonObject column = JsonFields.readObject(entry, "label", "width", "align");

            JsonFields.readText(column.get("label"), MenuConstants.LABEL_BYTES);
            validateAlignment(column);

            width = MenuParts.addWidth(column, width);
        }

        JsonFields.require(!columns.isEmpty(), "columns");

        for (JsonElement entry : JsonFields.readList(item.get("rows"), MenuConstants.MAX_PAGE_ROWS)) {
            JsonArray cells = JsonFields.readList(entry, MenuConstants.MAX_COLUMNS);

            JsonFields.require(cells.size() == columns.size(), "row");

            for (JsonElement cell : cells) JsonFields.readText(cell, MenuConstants.CELL_BYTES);
        }
    }

    /**
     * @param item A button.
     * @param ids Every page's id.
     */

    private static void validateButton(JsonObject item, Set<String> ids) {
        JsonFields.readObject(item, "kind", "label", "action", "help");

        String action = readAction(item);

        JsonFields.require(MenuParts.isServerAction(action) || action.equals(MenuParts.BACK)
                || MenuParts.getOpened(action, ids) != null || COMMANDS.contains(action), "button");
    }

    /**
     * @param kind What the control is, or null for an unknown kind.
     * @param item A control whose value the server is told.
     */

    private static void validateControl(ItemKind kind, JsonObject item) {
        JsonFields.require(MenuParts.isServerAction(readAction(item)), "control action");

        switch (kind) {
            case CHOICE -> {
                JsonFields.readObject(item, "kind", "label", "action", "help", "key", "choices", "value");

                JsonArray choices = JsonFields.readList(item.get("choices"), MenuConstants.MAX_PAGE_CHOICES);

                JsonFields.require(!choices.isEmpty(), "choices");
                MenuParts.validateChoices(choices, item.get("value"));
            }
            case TOGGLE -> {
                JsonFields.readObject(item, "kind", "label", "action", "help", "key", "value");
                JsonFields.readNumber(item.get("value"), 0, 1, 0);
            }
            case NUMBER -> validateNumber(item);
            case INPUT -> {
                JsonFields.readObject(item, "kind", "label", "action", "help", "key", "text", "most");
                JsonFields.readText(item.get("text"), MenuConstants.INPUT_BYTES);
                JsonFields.readNumber(item.get("most"), 1, MenuConstants.INPUT_BYTES, MenuConstants.DEFAULT_INPUT);
            }
            case null, default -> JsonFields.require(false, "item kind");
        }
    }

    /**
     * @param item A number the player sets.
     */

    private static void validateNumber(JsonObject item) {
        JsonFields.readObject(item, "kind", "label", "action", "help", "key", "low", "high", "step", "value");

        int low = JsonFields.readNumber(item.get("low"), -MenuConstants.MAX_NUMBER, MenuConstants.MAX_NUMBER, 0);
        int high = JsonFields.readNumber(item.get("high"), -MenuConstants.MAX_NUMBER, MenuConstants.MAX_NUMBER, MenuConstants.DEFAULT_HIGH);

        JsonFields.require(high > low, "number");
        JsonFields.readNumber(item.get("step"), 1, high - low, 1);
        JsonFields.readNumber(item.get("value"), low, high, low);
    }

    /**
     * @param object A text or a column.
     */

    private static void validateAlignment(JsonObject object) {
        JsonFields.require(ALIGNMENTS.contains(JsonFields.readText(object.get("align"), MenuConstants.IDENTIFIER_BYTES)), "align");
    }

    /**
     * Checks the label and help every control has.
     * @param item A button or a control.
     * @return Its action.
     */

    private static String readAction(JsonObject item) {
        JsonFields.require(!JsonFields.readText(item.get("label"), MenuConstants.LABEL_BYTES).isEmpty(), "label");
        JsonFields.readText(item.get("help"), MenuConstants.HELP_BYTES);

        return JsonFields.readText(item.get("action"), MenuConstants.ACTION_BYTES);
    }
}
