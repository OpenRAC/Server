package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.SuccessResponse;
import com.openrac.api.model.request.ServerRoleRequest;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.staff.ServerRoleService;

/**
 * Roles that count on one server only.
 */

public final class ServerRoleController implements Controller {
    private final ServerRoleService roles;
    private final ChangeNotifier notifier;

    /**
     * @param roles Changes them.
     * @param notifier Tells the servers and dashboards.
     */

    public ServerRoleController(ServerRoleService roles, ChangeNotifier notifier) {
        this.roles = roles;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/server-roles", "SERVER_ROLES").requires(Role.Permission.MANAGE_ADMINS).handle(this::handleList));
        routes.add(Route.staff(HttpMethod.POST, "/v1/server-roles", "SERVER_ROLE").requires(Role.Permission.MANAGE_ADMINS)
                .then(notifier::distribute, notifier::announce).handle(this::handleChange));
    }

    /**
     * @param context The request.
     * @return Every role on every server.
     */

    private MessageResponse handleList(ApiContext context) {
        return context.getPage().cut(roles.getRoles(context.getSql()));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleChange(ApiContext context) {
        ServerRoleRequest request = ServerRoleRequest.parse(context.getBody());
        context.getAudit().setTarget(request.scope() + "/" + request.account());
        context.getAudit().setReason(request.getRoleName());
        roles.change(context.getSql(), context.getStaff(), request);
        return new SuccessResponse();
    }
}
