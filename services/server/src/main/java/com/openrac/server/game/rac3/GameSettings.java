package com.openrac.server.game.rac3;

import com.openrac.common.net.packets.model.rac3.GameMode;
import com.openrac.server.system.constants.Rac3Constants;

/**
 * The settings object the party's host last published. An elected host inherits it, under the same
 * id.
 */

final class GameSettings {
    private int id; // 0 until the first settings arrive.
    private long revision;

    private int map; // 0 while settings are absent.
    private int mode;
    private int rules;
    private int limit;

    private boolean individual;
    private boolean launched;

    /**
     * Lets an elected host start again from any revision.
     */

    void forgetRevision() {
        revision = 0;
    }

    /**
     * Notes that the party is back in staging.
     */

    void setStaging() {
        launched = false;
    }

    /**
     * Drops the object its host released. The last mode, rules and limit stay for a match in play.
     */

    void release() {
        id = 0;
        map = 0;
        revision = 0;
    }

    /**
     * Takes over an accepted settings object.
     * @param message The settings.
     * @param individual Whether every player scores alone.
     */

    void apply(Rac3Message message, boolean individual) {
        id = message.getNetworkInt(0);
        revision = readRevision(message, Rac3Constants.SHORT_SETTINGS_BYTES);
        map = readMap(message);
        mode = readMode(message);
        rules = message.getInt(Rac3Constants.SETTINGS_RULES_OFFSET);
        this.individual = individual;

        // func_L39_00670438 reads the frag limit and capture target from consecutive bytes.
        limit = switch (GameMode.get(mode)) {
            case DEATHMATCH -> message.getByte(Rac3Constants.SETTINGS_FRAG_LIMIT_OFFSET);
            case CAPTURE_THE_FLAG -> message.getByte(Rac3Constants.SETTINGS_CAPTURE_TARGET_OFFSET);
            case SIEGE -> 0;
        };

        // The first seat's state tells when the game has launched.
        launched = message.getShort(Rac3Constants.SETTINGS_DATA_OFFSET + Rac3Constants.SEAT_STATE_COLUMN * Rac3Constants.RETAIL_CLIENTS)
                >= Rac3Constants.LAUNCHED_SEAT_STATE;
    }

    /**
     * Reads a settings object's map.
     * @param message The settings.
     * @return The map.
     */

    static int readMap(Rac3Message message) {
        return message.getShort(Rac3Constants.SETTINGS_MAP_OFFSET);
    }

    /**
     * Reads a settings object's mode.
     * @param message The settings.
     * @return The mode's number.
     */

    static int readMode(Rac3Message message) {
        return message.getInt(Rac3Constants.SETTINGS_MODE_OFFSET);
    }

    /**
     * Reads the revision at the end of a settings object or of its second half.
     * @param message Either half.
     * @param shortSize The size of the layout without a revision.
     * @return The revision, zero for the short layout.
     */

    static long readRevision(Rac3Message message, int shortSize) {
        // The short layout has no revision field, so it counts as zero.
        return message.getSize() == shortSize ? 0 : Integer.toUnsignedLong(message.getNetworkInt(shortSize));
    }

    /**
     * @return The object id, 0 while there are no settings.
     */

    int getId() {
        return id;
    }

    /**
     * @return The map, 0 while there are no settings.
     */

    int getMap() {
        return map;
    }

    /**
     * @return The mode's number.
     */

    int getMode() {
        return mode;
    }

    /**
     * @return The rules word.
     */

    int getRules() {
        return rules;
    }

    /**
     * @return The frag limit or capture target, 0 for neither.
     */

    int getLimit() {
        return limit;
    }

    /**
     * @return Whether the deathmatch is played without teams.
     */

    boolean isIndividual() {
        return individual;
    }

    /**
     * @return Whether the settings say the game has launched.
     */

    boolean isLaunched() {
        return launched;
    }

    /**
     * Tells whether a settings object may replace this one.
     * @param message The settings.
     * @return Whether it keeps the id and moves the revision forward.
     */

    boolean canFollow(Rac3Message message) {
        // Settings keep one id for the whole room.
        if (id != 0 && id != message.getNetworkInt(0)) return false;

        return revision == 0 || readRevision(message, Rac3Constants.SHORT_SETTINGS_BYTES) > revision;
    }
}
