package com.openrac.server.game.party;

/**
 * How far a player has come towards a seat, which decides what is still checked.
 */

public enum AdmissionStage {
    ASKING, // Everything is checked, and a locked party looks closed.
    GRANTED, // The password or an invitation has settled the party's lock.
    RESUMING, // It holds a seat, so only what can change is checked.
    REOPENING; // The creator resumes, whom its own guest list never named.

    /**
     * @return Whether the player holds a seat already.
     */

    boolean isSeated() {
        return this == RESUMING || this == REOPENING;
    }
}
