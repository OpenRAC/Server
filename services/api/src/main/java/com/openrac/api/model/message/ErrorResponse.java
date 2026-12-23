package com.openrac.api.model.message;

/**
 * The body of every failure.
 * @param error What went wrong.
 */

public record ErrorResponse(Detail error) implements MessageResponse {

    /**
     * @param code The stable code callers switch on.
     * @param message A sentence for people.
     */

    public record Detail(String code, String message) {}
}
