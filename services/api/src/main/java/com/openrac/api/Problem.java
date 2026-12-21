package com.openrac.api;

import java.util.Map;

/** A deliberately public error, with no underlying exception detail. */

final class Problem extends RuntimeException {
    final int status;
    final String code;

    Problem(int status, String code, String message) {
        super(message, null, false, false);
        this.status = status;
        this.code = code;
    }

    static Problem invalid() {
        return new Problem(422, "INVALID_INPUT", "Check the supplied fields and values.");
    }

    static Problem unauthorized() {
        return new Problem(401, "UNAUTHORIZED", "Authentication failed or expired.");
    }

    static Problem forbidden() {
        return new Problem(403, "FORBIDDEN", "This role cannot perform that operation.");
    }

    static Problem missing() {
        return new Problem(404, "NOT_FOUND", "Resource not found.");
    }

    static Problem unavailable() {
        return new Problem(409, "UNAVAILABLE", "The service is temporarily unavailable.");
    }

    Map<String, Object> body() {
        return Map.of("error", Map.of("code", code, "message", getMessage()));
    }
}
