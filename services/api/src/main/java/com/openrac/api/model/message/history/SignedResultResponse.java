package com.openrac.api.model.message.history;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.PageResponse;
import com.openrac.api.model.message.Unwrapped;

import java.util.UUID;

/**
 * One signed result. A stored envelope that no longer proves anything keeps only its first four fields.
 * @param id The match.
 * @param issuer The server that signed it.
 * @param endedAt When it ended.
 * @param verified Whether the signature still holds.
 * @param match The match itself.
 * @param detail The rest of the envelope, absent in lists.
 * @param receipts Its first deliveries, absent in lists.
 * @param conflicts How many other signatures claimed the same match, absent in lists.
 */

public record SignedResultResponse(UUID id, String issuer, String endedAt, boolean verified, @Unwrapped SignedMatchResponse match,
                                   @Unwrapped SignedDetailResponse detail, PageResponse<ReceiptResponse> receipts, Long conflicts)
        implements MessageResponse {}
