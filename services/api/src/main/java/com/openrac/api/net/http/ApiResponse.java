package com.openrac.api.net.http;

import com.google.gson.JsonElement;
import io.netty.handler.codec.http.HttpResponseStatus;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.StreamResponse;
import com.openrac.api.model.message.TextResponse;
import com.openrac.api.utils.JsonUtils;

/**
 * A pre-encoded answer, bounded by pagination and input limits.
 * @param status The HTTP status.
 * @param type The content type.
 * @param body The encoded body.
 * @param stream The subscription to open instead of closing, else null.
 */

public record ApiResponse(int status, String type, String body, StreamResponse stream) {
    private static final String JSON = "application/json; charset=utf-8";

    /**
     * @param message The committed result.
     * @param tree Its JSON after the personal data policy.
     * @return A success.
     */

    static ApiResponse success(MessageResponse message, JsonElement tree) {
        return new ApiResponse(HttpResponseStatus.OK.code(), JSON, JsonUtils.toJson(tree), message instanceof StreamResponse stream ? stream : null);
    }

    /**
     * @param message A result without personal data.
     * @return A success.
     */

    static ApiResponse success(MessageResponse message) {
        // Scrapers read text, everyone else JSON.
        if (message instanceof TextResponse text) return new ApiResponse(HttpResponseStatus.OK.code(), text.type(), text.text(), null);

        return success(message, message.toTree());
    }

    /**
     * @param problem A public error.
     * @return The failure, with no internal detail.
     */

    public static ApiResponse failure(ApiException problem) {
        return new ApiResponse(problem.status, JSON, JsonUtils.toJson(problem.toResponse()), null);
    }
}
