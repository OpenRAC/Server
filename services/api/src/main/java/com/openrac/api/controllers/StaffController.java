package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.SuccessResponse;
import com.openrac.api.model.request.ReasonRequest;
import com.openrac.api.model.request.StaffGrantRequest;
import com.openrac.api.model.request.StaffRevokeRequest;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.staff.StaffService;

/**
 * Who the operators are.
 */

public final class StaffController implements Controller {
    private static final String PATH = "/v1/admins";
    private static final String REVOKED = "REVOKE"; // The audit's reason when a role is taken away.

    private final StaffService staff;
    private final ChangeNotifier notifier;

    /**
     * @param staff Changes the roles.
     * @param notifier Tells the servers and dashboards.
     */

    public StaffController(StaffService staff, ChangeNotifier notifier) {
        this.staff = staff;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, PATH, "ADMINS").requires(Role.Permission.MANAGE_MODERATORS).handle(this::handleList));
        routes.add(declareChange(HttpMethod.PUT, "GRANT").handle(this::handleGrant));
        routes.add(declareChange(HttpMethod.POST, "GRANT").handle(this::handleGrant));
        routes.add(declareChange(HttpMethod.DELETE, "REVOKE").handle(this::handleRevoke));
        routes.add(Route.staff(HttpMethod.GET, PATH + "/{account:number}/history", "ROLE_HISTORY").requires(Role.Permission.MANAGE_MODERATORS)
                .handle(this::handleHistory));
        routes.add(Route.staff(HttpMethod.POST, PATH + "/{account:number}/totp/reset", "RESET_TOTP").requires(Role.Permission.KEYS)
                .then(notifier::announce, notifier::recheckSessions).handle(this::handleResetTwoFactor));
    }

    /**
     * @param method The verb.
     * @param action The audit's name for it.
     * @return The start of a route that changes a role.
     */

    private Route.Builder declareChange(HttpMethod method, String action) {
        return Route.staff(method, PATH, action).requires(Role.Permission.MANAGE_MODERATORS).structures("scopes")
                .then(notifier::distribute, notifier::announce, notifier::recheckSessions);
    }

    /**
     * @param context The request.
     * @return Every operator.
     */

    private MessageResponse handleList(ApiContext context) {
        return context.getPage().cut(staff.getMembers(context.getSql()));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleGrant(ApiContext context) {
        StaffGrantRequest request = StaffGrantRequest.parse(context.getBody());
        context.getAudit().setTarget(Long.toString(request.account()));
        context.getAudit().setReason(request.role().getWireName());
        staff.change(context.getSql(), context.getStaff(), request.account(), request.role(), request.appointment());
        return new SuccessResponse();
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleRevoke(ApiContext context) {
        StaffRevokeRequest request = StaffRevokeRequest.parse(context.getBody());
        context.getAudit().setTarget(Long.toString(request.account()));
        context.getAudit().setReason(REVOKED);
        staff.change(context.getSql(), context.getStaff(), request.account(), null, null);
        return new SuccessResponse();
    }

    /**
     * @param context The request.
     * @return Every change of one account's role.
     */

    private MessageResponse handleHistory(ApiContext context) {
        return context.getPage().toResponse(staff.getHistory(context.getSql(), context.getRequest().getId("account"), context.getPage()));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleResetTwoFactor(ApiContext context) {
        context.getAudit().setReason(ReasonRequest.parse(context.getBody()).reason());
        staff.resetTwoFactor(context.getSql(), context.getStaff(), context.getRequest().getId("account"));
        return new SuccessResponse();
    }
}
