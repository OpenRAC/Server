package com.openrac.server.game.moderation;

import io.netty.channel.embedded.EmbeddedChannel;

import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.game.session.Session;

/**
 * Players of the game's admin menu for the moderation tests, on channels in memory.
 */

public final class Players {
    public static final String OWNER_KEY = "c".repeat(64);
    public static final String PLAYER_KEY = "a".repeat(64);
    public static final String DEVICE = "b".repeat(64);

    private Players() {}

    /**
     * Creates a player that has said hello and logged in.
     * @param name The name it shows.
     * @param key Its verified key.
     * @return Its session.
     */

    public static Session create(String name, String key) {
        return create(name, key, DEVICE);
    }

    /**
     * Creates a player on a device of its own.
     * @param name The name it shows.
     * @param key Its verified key.
     * @param device Its install id.
     * @return Its session.
     */

    public static Session create(String name, String key, String device) {
        Session session = new Session(new EmbeddedChannel(), name, false, false, true);

        session.getClient().setExtensions(CapabilityConstants.EXT_FILTERS | CapabilityConstants.EXT_ADMIN);
        session.getClient().enableChat(false);
        session.identify(name, key, device, 0);

        return session;
    }
}
