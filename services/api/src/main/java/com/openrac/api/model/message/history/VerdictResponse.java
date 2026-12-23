package com.openrac.api.model.message.history;

import com.openrac.api.model.message.MessageResponse;

/**
 * What staff just decided about a claim.
 * @param id The claim's number.
 * @param verdict The decision.
 */

public record VerdictResponse(long id, String verdict) implements MessageResponse {}
