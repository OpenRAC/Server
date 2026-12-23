package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.system.constants.WebAuthConstants;

/**
 * Whether a name can be registered, with the puzzle to solve first.
 * @param available Whether the name is free.
 * @param status The hub's word for its state.
 * @param challenge The puzzle's ticket, or null when unavailable.
 * @param difficulty Leading zero bits the solution needs, or null when unavailable.
 * @param expiresAt When the ticket ends, or null when unavailable.
 */

public record WebNameResponse(boolean available, String status, String challenge, Integer difficulty, String expiresAt) implements MessageResponse {

    /**
     * @param status The hub's word for its state.
     * @return The answer for a name nobody can take.
     */

    public static WebNameResponse unavailable(String status) {
        return new WebNameResponse(false, status, null, null, null);
    }

    /**
     * @param status The hub's word for its state.
     * @param challenge The puzzle's ticket.
     * @param expiresAt When the ticket ends.
     * @return The answer for a free name.
     */

    public static WebNameResponse available(String status, String challenge, String expiresAt) {
        return new WebNameResponse(true, status, challenge, WebAuthConstants.WORK_BITS, expiresAt);
    }
}
