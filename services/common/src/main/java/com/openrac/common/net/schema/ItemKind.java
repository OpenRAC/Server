package com.openrac.common.net.schema;

import java.util.Locale;

/**
 * What an item on a screen or page is, by the name its "kind" field gives.
 */

enum ItemKind {
    TEXT,
    TABLE,
    BUTTON,
    CHOICE,
    TOGGLE,
    NUMBER,
    INPUT;

    /**
     * @param name The item's kind field.
     * @return The kind, or null for a name no schema has.
     */

    static ItemKind get(String name) {
        for (ItemKind kind : values()) {
            // The constants' names are the documents' own, in lower case.
            if (kind.name().toLowerCase(Locale.ROOT).equals(name)) return kind;
        }

        return null;
    }
}
