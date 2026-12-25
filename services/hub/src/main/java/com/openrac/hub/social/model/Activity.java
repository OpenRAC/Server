package com.openrac.hub.social.model;

/**
 * What a friend is doing. Only an opted-in server address can carry a join flag.
 * @param seen When it was last heard of, or 0.
 * @param text What the launcher shows.
 * @param server The game server's address, or empty.
 * @param joinable Whether friends may follow.
 * @param platform The platform's number, or -1.
 * @param input The controller's number, or -1.
 * @param label The name of a custom platform, or empty.
 * @param game The online game's name, such as "rac4", or empty when the launcher does not say.
 */

public record Activity(long seen, String text, String server, boolean joinable, int platform, int input, String label,
                       String game) {
    /**
     * @param seen When it was last heard of, or 0.
     * @param text What the launcher shows.
     * @return An activity without a server.
     */

    public static Activity create(long seen, String text) {
        return new Activity(seen, text, "", false, -1, -1, "", "");
    }
}
