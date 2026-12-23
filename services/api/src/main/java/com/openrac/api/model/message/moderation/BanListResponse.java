package com.openrac.api.model.message.moderation;

import com.openrac.api.model.message.MessageResponse;

/**
 * How one ban list subscription is doing.
 * @param issuer Who publishes the list.
 * @param url Where it is read, absent for readers who may not change it.
 * @param publicKey The key its signature must match.
 * @param serial The last accepted revision.
 * @param status PENDING, FRESH, STALE, EXPIRED, INVALID or REVOKED.
 * @param lastResult How the last fetch ended.
 * @param stale Whether anything but FRESH applies.
 * @param eligible Whether the list counts for a public listing.
 * @param lastFetch The last attempt, absent before the first.
 * @param lastSuccess The last success, absent before the first.
 * @param issuedAt When the list was signed, absent without one.
 * @param expiresAt When it stops applying, absent without one.
 * @param entries How many decisions it holds.
 * @param exceptions How many players this network exempts.
 */

public record BanListResponse(String issuer, String url, String publicKey, long serial, String status, String lastResult, boolean stale,
                              boolean eligible, String lastFetch, String lastSuccess, String issuedAt, String expiresAt, int entries,
                              int exceptions) implements MessageResponse {}
