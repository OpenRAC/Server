package com.openrac.server.game.room;

/**
 * The settings object the party's host last published. An elected host inherits it, under the same
 * id. Each game reads its own layout.
 */

public abstract class SharedSettings {
    private int id; // 0 until the first settings arrive.

    private int map; // 0 while settings are absent.
    private int mode;

    private boolean individual;
    private boolean launched;

    /**
     * Lets an elected host publish as if it were the first.
     */

    protected void elect() {}

    /**
     * Notes that the party is back in staging.
     */

    void setStaging() {
        launched = false;
    }

    /**
     * Drops the object its host released. The last mode, rules and limit stay for a match in play.
     */

    protected void release() {
        id = 0;
        map = 0;
    }

    /**
     * Takes over an accepted settings object.
     * @param message The settings.
     * @param individual Whether every player scores alone.
     */

    void apply(GameMessage message, boolean individual) {
        id = message.getNetworkInt(0);
        map = readMap(message);
        mode = readMode(message);
        this.individual = individual;
        launched = readRest(message);
    }

    /**
     * Takes over what only this game's settings hold.
     * @param message The settings.
     * @return Whether they say the game has launched.
     */

    protected abstract boolean readRest(GameMessage message);

    /**
     * Reads a settings object's map.
     * @param message The settings.
     * @return The map.
     */

    protected abstract int readMap(GameMessage message);

    /**
     * Reads a settings object's mode.
     * @param message The settings.
     * @return The mode's number.
     */

    protected abstract int readMode(GameMessage message);

    /**
     * @return The object id, 0 while there are no settings.
     */

    public int getId() {
        return id;
    }

    /**
     * @return The map, 0 while there are no settings.
     */

    public int getMap() {
        return map;
    }

    /**
     * @return The mode's number.
     */

    public int getMode() {
        return mode;
    }

    /**
     * @return The rules word a result is signed with.
     */

    public abstract int getRules();

    /**
     * @return The score that ends the match in the game's own unit, 0 for none.
     */

    public abstract int getLimit();

    /**
     * @return Whether the match is played without teams.
     */

    public boolean isIndividual() {
        return individual;
    }

    /**
     * @return Whether the settings say the game has launched.
     */

    public boolean isLaunched() {
        return launched;
    }

    /**
     * Tells whether a settings object may replace this one.
     * @param message The settings.
     * @return Whether it keeps the one id of the whole room.
     */

    protected boolean canFollow(GameMessage message) {
        return id == 0 || id == message.getNetworkInt(0);
    }
}
