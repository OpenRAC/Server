package com.openrac.api.net.http;

import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.model.auth.WebSession;
import com.openrac.common.database.Sql;

/**
 * One request on its way through the router: what was asked, by whom, in which transaction, and what
 * the audit will say about it.
 */

public final class ApiContext {
    private final ApiRequest request;
    private final AuditRecord audit;
    private Sql sql;
    private StaffPrincipal staff; // Null outside staff routes.
    private WebSession webSession; // Null outside website routes.

    /**
     * @param request The decoded request.
     */

    ApiContext(ApiRequest request) {
        this.request = request;
        audit = new AuditRecord(request.getIp(), request.getRoute().getMethod().name());
    }

    /**
     * @return The decoded request.
     */

    public ApiRequest getRequest() {
        return request;
    }

    /**
     * @return The route it resolved to.
     */

    public Route getRoute() {
        return request.getRoute();
    }

    /**
     * @return Its body.
     */

    public RequestBody getBody() {
        return request.getBody();
    }

    /**
     * @return Its query filters.
     */

    public QueryFilters getFilters() {
        return request.getFilters();
    }

    /**
     * @return The page it asked for.
     */

    public PageRequest getPage() {
        return request.getFilters().getPage();
    }

    /**
     * @return What the audit will say about it.
     */

    public AuditRecord getAudit() {
        return audit;
    }

    /**
     * @return The request's transaction, or the pool during a preparation.
     */

    public Sql getSql() {
        return sql;
    }

    /**
     * @return The operator, on staff routes.
     */

    public StaffPrincipal getStaff() {
        return staff;
    }

    /**
     * @return The player's session, on website routes that take one.
     */

    public WebSession getWebSession() {
        return webSession;
    }

    /**
     * @param sql The transaction or the pool.
     */

    void setSql(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param staff The operator behind the request.
     */

    void setStaff(StaffPrincipal staff) {
        this.staff = staff;
        audit.setActor(staff.id());
    }

    /**
     * @param webSession The player's session, or a visitor's.
     */

    void setWebSession(WebSession webSession) {
        this.webSession = webSession;
        // The audit calls a visitor anonymous.
        if (!webSession.isVisitor()) audit.setActor(webSession.account());
    }
}
