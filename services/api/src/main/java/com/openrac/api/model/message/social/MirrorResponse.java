package com.openrac.api.model.message.social;

/**
 * One copy of the players' homes on another hub.
 * @param id A digest of its address.
 * @param state How it is doing.
 * @param pending How many changes it has yet to receive.
 * @param lastAttempt The last attempt.
 * @param lastSuccess The last success.
 * @param failures Failures in a row.
 */

public record MirrorResponse(String id, String state, int pending, String lastAttempt, String lastSuccess, int failures) {}
