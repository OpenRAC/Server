package com.openrac.api.net.http;

/**
 * What the audit will say about one request. Handlers refine it as they learn who and what is
 * involved, so a failure halfway is recorded as precisely as a success.
 */

public final class AuditRecord {
    private static final String ANONYMOUS = "ANONYMOUS";

    private final String ip;
    private String actor = ANONYMOUS;
    private String action;
    private String target = "";
    private String reason = "";
    private boolean revealed;

    /**
     * @param ip The caller's address.
     * @param action The name until a route claims the request.
     */

    AuditRecord(String ip, String action) {
        this.ip = ip;
        this.action = action;
    }

    /**
     * Records that the caller read personal data.
     */

    public void reveal() {
        revealed = true;
    }

    /**
     * @return Whether the caller read personal data.
     */

    boolean isRevealed() {
        return revealed;
    }

    /**
     * @return The caller's address.
     */

    public String getIp() {
        return ip;
    }

    /**
     * @return The account behind the request, or ANONYMOUS.
     */

    public String getActor() {
        return actor;
    }

    /**
     * @return What was done.
     */

    public String getAction() {
        return action;
    }

    /**
     * @return What it was done to.
     */

    public String getTarget() {
        return target;
    }

    /**
     * @return Why, in the actor's words.
     */

    public String getReason() {
        return reason;
    }

    /**
     * @param account The account behind the request.
     */

    public void setActor(long account) {
        actor = Long.toString(account);
    }

    /**
     * @param action What was done.
     */

    public void setAction(String action) {
        this.action = action;
    }

    /**
     * @param target What it was done to.
     */

    public void setTarget(String target) {
        this.target = target;
    }

    /**
     * @param reason Why, in the actor's words.
     */

    public void setReason(String reason) {
        this.reason = reason;
    }
}
