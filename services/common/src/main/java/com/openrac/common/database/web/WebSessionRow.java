package com.openrac.common.database.web;

/**
 * One signed-in browser.
 * @param tokenHash The digest of its bearer token.
 * @param id The public id its owner ends it with.
 * @param accountId The signed-in account.
 * @param method The proof it was issued for.
 * @param issued When it was issued, in milliseconds.
 * @param expires When it ends, in milliseconds.
 */

public record WebSessionRow(String tokenHash, String id, long accountId, String method, long issued, long expires) {}
