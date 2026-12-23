package com.openrac.server.game.match;

import com.openrac.common.net.packets.values.Participation;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.MatchConstants;

/**
 * How long one console played in a match, and how it left. Loading and being away are no play time.
 */

final class Attendance {
    private final Session session;
    private final int client;

    private Participation state = Participation.PRESENT;
    private int played; // In milliseconds, up to the last departure.
    private long since = -1; // When it last started playing, -1 while it does not.
    private long hostAction = Long.MIN_VALUE; // When it last removed a player as the host.

    /**
     * Starts without play time: the match still loads.
     * @param session The console's session.
     * @param client Its slot in the party.
     */

    Attendance(Session session, int client) {
        this.session = session;
        this.client = client;
    }

    /**
     * Starts counting, once the match has loaded.
     * @param now Elapsed milliseconds from Clock.now().
     */

    void start(long now) {
        // A second start would drop the time already played.
        if (isPresent() && since < 0) since = now;
    }

    /**
     * Counts on after the connection came back.
     * @param now Elapsed milliseconds from Clock.now().
     */

    void resume(long now) {
        state = Participation.PRESENT;
        start(now);
    }

    /**
     * Stops counting.
     * @param reason How the console left.
     * @param now Elapsed milliseconds from Clock.now().
     */

    void stop(Participation reason, long now) {
        played = getPlayed(now);
        since = -1;
        state = reason;
    }

    /**
     * Notes that the console removed a player as the host.
     * @param now Elapsed milliseconds from Clock.now().
     */

    void noteHostAction(long now) {
        hostAction = now;
    }

    /**
     * @param now Elapsed milliseconds from Clock.now().
     * @return Whether it removed a player in the last minute.
     */

    boolean hasActedLately(long now) {
        return hostAction >= now - MatchConstants.HOST_ACTION_WINDOW_MS;
    }

    /**
     * @return Whether it is in the match right now.
     */

    boolean isPresent() {
        return state == Participation.PRESENT;
    }

    /**
     * @param now Elapsed milliseconds from Clock.now().
     * @return How long it played, in milliseconds.
     */

    int getPlayed(long now) {
        return played + (since < 0 ? 0 : (int) Math.max(0, now - since));
    }

    /**
     * @return How it takes part, or how it left.
     */

    Participation getState() {
        return state;
    }

    /**
     * @return The console's session.
     */

    Session getSession() {
        return session;
    }

    /**
     * @return Its slot in the party.
     */

    int getClient() {
        return client;
    }
}
