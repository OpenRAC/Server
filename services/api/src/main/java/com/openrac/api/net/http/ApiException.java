package com.openrac.api.net.http;

import com.openrac.api.model.message.ErrorResponse;

/**
 * A deliberately public error, with no underlying exception detail.
 */

public final class ApiException extends RuntimeException {
    public final int status;
    public final String code;

    /**
     * @param status The HTTP status.
     * @param code The stable code callers switch on.
     * @param message A sentence for people.
     */

    public ApiException(int status, String code, String message) {
        super(message, null, false, false);
        this.status = status;
        this.code = code;
    }

    /**
     * @return A field, filter or value the contract refuses.
     */

    public static ApiException invalid() {
        return new ApiException(422, "INVALID_INPUT", "Check the supplied fields and values.");
    }

    /**
     * @return A body or URL that does not decode.
     */

    public static ApiException malformed() {
        return new ApiException(400, "BAD_REQUEST", "Malformed JSON or URL.");
    }

    /**
     * @return A missing, wrong or expired credential.
     */

    public static ApiException unauthorized() {
        return new ApiException(401, "UNAUTHORIZED", "Authentication failed or expired.");
    }

    /**
     * @return A caller without the right to this operation.
     */

    public static ApiException forbidden() {
        return new ApiException(403, "FORBIDDEN", "This role cannot perform that operation.");
    }

    /**
     * @return An unknown path or record.
     */

    public static ApiException missing() {
        return new ApiException(404, "NOT_FOUND", "Resource not found.");
    }

    /**
     * @param message What to wait for, in one sentence.
     * @return A caller over its allowance.
     */

    public static ApiException limited(String message) {
        return new ApiException(429, "RATE_LIMITED", message);
    }

    /**
     * @return A database, hub or region that did not answer.
     */

    public static ApiException unavailable() {
        return new ApiException(503, "UNAVAILABLE", "The service is temporarily unavailable.");
    }

    /**
     * @return The body every failure answers with.
     */

    public ErrorResponse toResponse() {
        return new ErrorResponse(new ErrorResponse.Detail(code, getMessage()));
    }
}
