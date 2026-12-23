package com.openrac.common.model.web;

import java.util.Locale;

/**
 * Who may read one part of a player's website profile.
 */

public enum Visibility {
    PUBLIC, FRIENDS, PRIVATE;

    /**
     * @param label A lowercase label from a request or the database.
     * @return The matching visibility, or null for any other word.
     */

    public static Visibility find(String label) {
        for (Visibility visibility : values()) {
            // Only the published lowercase spelling is accepted.
            if (visibility.getLabel().equals(label)) return visibility;
        }

        return null;
    }

    /**
     * @return The word the website and the database use.
     */

    public String getLabel() {
        return name().toLowerCase(Locale.ROOT);
    }
}
