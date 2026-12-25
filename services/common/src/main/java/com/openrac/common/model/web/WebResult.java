package com.openrac.common.model.web;

import java.util.Locale;

/**
 * The hub's answers to a website request that the API tells apart.
 */

public enum WebResult {
    OK, FREE, TAKEN, CLOSE, COOLDOWN, PASSWORD, MISSING, BUSY, PAUSED, QUOTA, OWNER, APPROVED, REFUSED;

    /**
     * @param text The result text of a hub reply.
     * @return The matching result, or REFUSED for any other refusal.
     */

    public static WebResult find(String text) {
        for (WebResult result : values()) {
            // Results travel as lowercase words.
            if (result.name().toLowerCase(Locale.ROOT).equals(text)) return result;
        }

        return REFUSED;
    }
}
