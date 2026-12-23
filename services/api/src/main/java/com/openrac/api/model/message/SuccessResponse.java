package com.openrac.api.model.message;

/**
 * Confirms a change that has nothing else to report.
 * @param ok Always true, failures have their own body.
 */

public record SuccessResponse(boolean ok) implements MessageResponse {

    /**
     * Confirms a committed change.
     */

    public SuccessResponse() {
        this(true);
    }
}
