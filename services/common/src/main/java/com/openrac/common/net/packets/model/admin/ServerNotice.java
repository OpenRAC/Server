package com.openrac.common.net.packets.model.admin;

import com.openrac.common.net.schema.MenuParts;
import com.openrac.common.system.constants.MenuConstants;

/**
 * A line for players, with at most one thing to choose. Only local, non-executable menu callbacks
 * are permitted.
 * @param kind How it is shown.
 * @param text What it says.
 * @param action The server action it offers, or empty.
 */

public record ServerNotice(NoticeKind kind, String text, String action) {
    /**
     * Rejects unsupported texts and actions even on an authenticated link.
     */

    public ServerNotice {
        // The game shows the text as it is.
        if (kind == null || !isReadable(text) || action == null || !action.isEmpty() && !MenuParts.isServerAction(action))
            throw new IllegalArgumentException("Invalid notice.");
    }

    /**
     * @param text The notice's text.
     * @return Whether every client can show it.
     */

    private static boolean isReadable(String text) {
        return text != null && !text.isBlank() && text.equals(text.strip()) && text.codePointCount(0, text.length()) <= MenuConstants.NOTICE_CHARACTERS
                && text.codePoints().noneMatch(point -> Character.isISOControl(point) || Character.getType(point) == Character.SURROGATE);
    }
}
