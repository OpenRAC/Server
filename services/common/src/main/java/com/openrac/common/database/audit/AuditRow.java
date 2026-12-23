package com.openrac.common.database.audit;

/**
 * One entry of the append-only audit.
 * @param id The entry's number, zero until it is stored.
 * @param time When it happened, in milliseconds since 1970.
 * @param actor The account behind it, or a role such as SYSTEM.
 * @param action What was done.
 * @param target What it was done to.
 * @param reason Why, in the actor's words.
 * @param result OK, or the code it failed with.
 * @param ip The actor's address, empty when none applies.
 */

public record AuditRow(long id, long time, String actor, String action, String target, String reason, String result, String ip) {
    public static final String OK = "OK";

    /**
     * An entry about to be stored.
     * @param actor The account behind it, or a role such as SYSTEM.
     * @param action What was done.
     * @param target What it was done to.
     * @param reason Why, in the actor's words.
     * @param result OK, or the code it failed with.
     * @param ip The actor's address, empty when none applies.
     */

    public AuditRow(String actor, String action, String target, String reason, String result, String ip) {
        this(0, System.currentTimeMillis(), actor, action, target, reason, result, ip);
    }
}
