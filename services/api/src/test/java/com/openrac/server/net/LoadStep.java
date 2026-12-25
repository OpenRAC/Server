package com.openrac.server.net;

/**
 * One message a player sends at a time of the script.
 * @param time Nanoseconds since the script began.
 * @param channel The game's channel.
 * @param body The game's message.
 * @param tick The first tick it holds, counted from the script's beginning, or -1 for an event.
 * @param ticks How many ticks it holds.
 */

record LoadStep(long time, int channel, byte[] body, int tick, int ticks) {
    /**
     * @return Whether it is movement, which only has to arrive in time.
     */

    boolean isMovement() {
        return tick >= 0;
    }
}
