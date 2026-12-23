package com.openrac.api.utils;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;

/**
 * The one JSON encoder behind every response, stored document and stream event.
 */

public final class JsonUtils {
    private static final Gson gson = new GsonBuilder().registerTypeAdapterFactory(new UnwrappingAdapterFactory()).create();

    private JsonUtils() {}

    /**
     * @param value A record, collection or JSON tree.
     * @return Its JSON text, without absent fields.
     */

    public static String toJson(Object value) {
        return gson.toJson(value);
    }

    /**
     * @param value A record or collection.
     * @return Its JSON tree, for a projection to edit.
     */

    public static JsonElement toTree(Object value) {
        return gson.toJsonTree(value);
    }

    /**
     * @param json Text this class encoded earlier.
     * @param type What it reads as.
     * @param <T> What it reads as.
     * @return The value, or null for null text.
     */

    public static <T> T fromJson(String json, Class<T> type) {
        return gson.fromJson(json, type);
    }
}
