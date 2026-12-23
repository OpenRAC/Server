package com.openrac.server.database.moderation;

/**
 * One operator decision for the local audit log.
 * @param time When it was made, in UTC milliseconds.
 * @param actor The operator's subject key.
 * @param name The operator's name.
 * @param action What was done.
 * @param target Whom or what it was done to.
 * @param minutes How long it lasts, 0 for good.
 * @param reason Why.
 */

public record AuditEntry(long time, String actor, String name, String action, String target, int minutes, String reason) {}
