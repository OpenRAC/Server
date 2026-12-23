package com.openrac.common.net.schema;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import com.openrac.common.system.constants.MenuConstants;

import java.util.Set;

/**
 * The parts every schema shares: actions, column widths and choices.
 */

public final class MenuParts {
    static final String BACK = "back";

    private static final String SERVER_PREFIX = "server:";
    private static final String OPEN_PREFIX = "open:";

    private MenuParts() {}

    /**
     * Adds a column's share to the table's width.
     * @param column The column.
     * @param width The shares before it.
     * @return The shares so far, which may not pass the whole width.
     */

    static int addWidth(JsonObject column, int width) {
        int share = JsonFields.readNumber(column.get("width"), 1, MenuConstants.FULL_WIDTH, 0);

        JsonFields.require(share > 0 && width + share <= MenuConstants.FULL_WIDTH, "width");

        return width + share;
    }

    /**
     * Checks a choice's labels and which one it starts on.
     * @param choices The labels, at least one.
     * @param value The index it starts on, null for the first.
     */

    static void validateChoices(JsonArray choices, JsonElement value) {
        for (JsonElement choice : choices) JsonFields.readText(choice, MenuConstants.LABEL_BYTES);

        JsonFields.readNumber(value, 0, choices.size() - 1, 0);
    }

    /**
     * @param action A control's action.
     * @param screens The description's own screens.
     * @return The screen it opens, or null when it opens none of them.
     */

    static String getOpened(String action, Set<String> screens) {
        // Only an open action names a screen.
        if (!action.startsWith(OPEN_PREFIX)) return null;

        String screen = action.substring(OPEN_PREFIX.length());

        // Each caller has its own answer to an unknown screen.
        return screens.contains(screen) ? screen : null;
    }

    /**
     * @param action A control's or a notice's action.
     * @return Whether it asks the server to do something, by a valid key.
     */

    public static boolean isServerAction(String action) {
        return action.startsWith(SERVER_PREFIX) && JsonFields.isIdentifier(action.substring(SERVER_PREFIX.length()));
    }
}
