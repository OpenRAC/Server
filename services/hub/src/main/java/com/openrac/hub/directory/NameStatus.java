package com.openrac.hub.directory;

import com.openrac.hub.model.Refusal;

import java.util.Locale;

/**
 * Whether a name can be claimed. The code answers the launcher's and the website's lookup.
 */

public enum NameStatus {
    FREE(null),
    TAKEN(Refusal.TAKEN),
    CLOSE(Refusal.CLOSE), // Too easy to mistake for a taken one.
    INVALID(Refusal.INVALID);

    private final Refusal refusal;

    /**
     * @param refusal What a claim is answered with, or null when it may go on.
     */

    NameStatus(Refusal refusal) {
        this.refusal = refusal;
    }

    /**
     * @param name The wanted spelling.
     * @param holder The spelling that is held.
     * @return Whether it is that name or only looks like it.
     */

    static NameStatus compare(String name, String holder) {
        // An exact held name is taken, a lookalike is only close.
        return name.equalsIgnoreCase(holder) ? TAKEN : CLOSE;
    }

    /**
     * Refuses a claim on a name that is not free.
     */

    public void requireFree() {
        // The reason tells the player which other name to try.
        if (refusal != null) throw refusal.create();
    }

    /**
     * @return The status as the protocol spells it.
     */

    public String getCode() {
        return name().toLowerCase(Locale.ROOT);
    }
}
