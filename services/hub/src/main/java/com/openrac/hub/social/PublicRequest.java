package com.openrac.hub.social;

/**
 * Requests to a home that need no player's signature, by the word they open with.
 */

enum PublicRequest {
    LOOKUP("lookup:"), // An identity's public state.
    PUBLISH("publish:"), // A redirect to a new home.
    MOVE("move:"), // A redirect that leads here.
    CLAN("clan:"), // A clan's public details.
    COPY("copy:"); // A record kept for another hub.

    private final String prefix;

    /**
     * @param prefix The word and its colon.
     */

    PublicRequest(String prefix) {
        this.prefix = prefix;
    }

    /**
     * @param request A request.
     * @return Its kind, or null for a signed one.
     */

    static PublicRequest find(String request) {
        for (PublicRequest type : values()) {
            // No prefix opens another one.
            if (request.startsWith(type.prefix)) return type;
        }

        return null;
    }

    /**
     * @param request A request of this kind.
     * @return Its argument.
     */

    String getArgument(String request) {
        return request.substring(prefix.length());
    }
}
