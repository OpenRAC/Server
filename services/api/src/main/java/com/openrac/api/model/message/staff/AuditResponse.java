package com.openrac.api.model.message.staff;

/**
 * One entry of the audit.
 * @param id Its number.
 * @param actor The account behind it, or a role such as SYSTEM.
 * @param action What was done.
 * @param target What it was done to.
 * @param reason Why, in the actor's words.
 * @param result OK, or the code it failed with.
 * @param clientIp The actor's address, masked unless revealed.
 * @param time When.
 */

public record AuditResponse(long id, String actor, String action, String target, String reason, String result, String clientIp, String time) {}
