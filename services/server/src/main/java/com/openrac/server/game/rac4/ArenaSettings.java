package com.openrac.server.game.rac4;

import com.openrac.server.game.party.PartySettings;
import com.openrac.server.game.room.GameMessage;
import com.openrac.server.game.room.SharedSettings;
import com.openrac.server.system.constants.Rac4Constants;

/**
 * Deadlocked's settings object, with the rules the host sends beside it.
 */

final class ArenaSettings extends SharedSettings {
    private final PartySettings listing;

    private HostRules sent; // Null until the host sends its rules to the players.

    /**
     * @param listing What the host lists the room with, which has its rules first.
     */

    ArenaSettings(PartySettings listing) {
        this.listing = listing;
    }

    /**
     * Takes over the rules the host sends to its players, which count from then on.
     * @param message The rules packet.
     */

    void setRules(GameMessage message) {
        byte[] rules = new byte[Rac4Constants.RULES_BYTES];

        message.body().get(2, rules);
        sent = new HostRules(rules);
    }

    /**
     * @param message The settings.
     * @return Whether they say the game has launched.
     */

    @Override
    protected boolean readRest(GameMessage message) {
        return message.getByte(Rac4Constants.SETTINGS_STATES_OFFSET) >= Rac4Constants.LAUNCHED_SEAT_STATE;
    }

    /**
     * Reads a settings object's map.
     * @param message The settings.
     * @return The map.
     */

    @Override
    protected int readMap(GameMessage message) {
        return message.getShort(Rac4Constants.SETTINGS_MAP_OFFSET);
    }

    /**
     * Reads a settings object's mode.
     * @param message The settings.
     * @return The mode's number.
     */

    @Override
    protected int readMode(GameMessage message) {
        return message.getByte(Rac4Constants.SETTINGS_MODE_OFFSET);
    }

    /**
     * @return The rules as the players last heard them.
     */

    HostRules getHostRules() {
        // Until the host sends them the advert has them.
        return sent == null ? HostRules.of(listing.getAdvert()) : sent;
    }

    /**
     * @return The rule bits a result is signed with.
     */

    @Override
    public int getRules() {
        return getHostRules().getWord(getMode());
    }

    /**
     * @return The score that ends the match in the mode's own unit, 0 for none.
     */

    @Override
    public int getLimit() {
        return getHostRules().getLimit(getMode());
    }
}
