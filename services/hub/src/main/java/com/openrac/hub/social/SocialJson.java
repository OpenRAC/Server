package com.openrac.hub.social;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * JSON as stored homes and launcher replies spell it: characters like &lt; stay as they are.
 */

final class SocialJson {
    static final Gson gson = new GsonBuilder().disableHtmlEscaping().create();

    /**
     * @param value A reply.
     * @return Its JSON.
     */

    static String write(Object value) {
        return gson.toJson(value);
    }
}
