package com.openrac.api.model.message.web;

/**
 * One signed-in browser, without its token.
 * @param id The id its owner ends it with.
 * @param method The proof it was issued for.
 * @param current Whether it is the one asking.
 * @param createdAt When it was issued.
 * @param expiresAt When it ends.
 */

public record WebSessionInfoResponse(String id, String method, boolean current, String createdAt, String expiresAt) {}
