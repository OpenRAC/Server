package com.openrac.common.model.web;

import java.util.Locale;

/**
 * The proof a website session was issued for.
 */

public enum SignInMethod {
    PASSWORD, RECOVERY, LAUNCHER;

    /**
     * @return The word the website and the database use.
     */

    public String getLabel() {
        return name().toLowerCase(Locale.ROOT);
    }
}
