package com.openrac.server.game.rac3;

import com.openrac.common.net.packets.model.rac3.GameMode;
import com.openrac.server.game.room.GameMessage;
import com.openrac.server.game.room.SharedSettings;
import com.openrac.server.system.constants.Rac3Constants;

/**
 * Up Your Arsenal's settings object, which newer hosts number with each change.
 */

final class GameSettings extends SharedSettings {
    private long revision;

    private int rules;
    private int limit;

    /**
     * Lets an elected host start again from any revision.
     */

    @Override
    protected void elect() {
        revision = 0;
    }

    /**
     * Drops the object its host released. The last mode, rules and limit stay for a match in play.
     */

    @Override
    protected void release() {
        super.release();
        revision = 0;
    }

    /**
     * Takes over the revision, the rules and the limit.
     * @param message The settings.
     * @return Whether they say the game has launched.
     */

    @Override
    protected boolean readRest(GameMessage message) {
        revision = readRevision(message, Rac3Constants.SHORT_SETTINGS_BYTES);
        rules = message.getInt(Rac3Constants.SETTINGS_RULES_OFFSET);

        // func_L39_00670438 reads the frag limit and capture target from consecutive bytes.
        limit = switch (GameMode.get(readMode(message))) {
            case DEATHMATCH -> message.getByte(Rac3Constants.SETTINGS_FRAG_LIMIT_OFFSET);
            case CAPTURE_THE_FLAG -> message.getByte(Rac3Constants.SETTINGS_CAPTURE_TARGET_OFFSET);
            case SIEGE -> 0;
        };

        // The first seat's state tells when the game has launched.
        return message.getShort(Rac3Constants.SETTINGS_DATA_OFFSET + Rac3Constants.SEAT_STATE_COLUMN * Rac3Constants.RETAIL_CLIENTS)
                >= Rac3Constants.LAUNCHED_SEAT_STATE;
    }

    /**
     * Reads a settings object's map.
     * @param message The settings.
     * @return The map.
     */

    @Override
    protected int readMap(GameMessage message) {
        return message.getShort(Rac3Constants.SETTINGS_MAP_OFFSET);
    }

    /**
     * Reads a settings object's mode.
     * @param message The settings.
     * @return The mode's number.
     */

    @Override
    protected int readMode(GameMessage message) {
        return message.getInt(Rac3Constants.SETTINGS_MODE_OFFSET);
    }

    /**
     * Reads the revision at the end of a settings object or of its second half.
     * @param message Either half.
     * @param shortSize The size of the layout without a revision.
     * @return The revision, zero for the short layout.
     */

    static long readRevision(GameMessage message, int shortSize) {
        // The short layout has no revision field, so it counts as zero.
        return message.getSize() == shortSize ? 0 : Integer.toUnsignedLong(message.getNetworkInt(shortSize));
    }

    /**
     * @return The rules word.
     */

    @Override
    public int getRules() {
        return rules;
    }

    /**
     * @return The frag limit or capture target, 0 for neither.
     */

    @Override
    public int getLimit() {
        return limit;
    }

    /**
     * Tells whether a settings object may replace this one.
     * @param message The settings.
     * @return Whether it keeps the id and moves the revision forward.
     */

    @Override
    protected boolean canFollow(GameMessage message) {
        // Settings keep one id for the whole room.
        if (!super.canFollow(message)) return false;

        return revision == 0 || readRevision(message, Rac3Constants.SHORT_SETTINGS_BYTES) > revision;
    }
}
