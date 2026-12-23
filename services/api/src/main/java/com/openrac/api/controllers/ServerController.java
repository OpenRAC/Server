package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.SuccessResponse;
import com.openrac.api.model.request.NoticeRequest;
import com.openrac.api.model.request.ReasonRequest;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.network.MenuService;
import com.openrac.api.service.network.ServerCommandService;
import com.openrac.api.service.network.ServerService;

/**
 * The registered servers, and what staff may have them do.
 */

public final class ServerController implements Controller {
    private final ServerService servers;
    private final MenuService menus;
    private final ServerCommandService commands;
    private final ChangeNotifier notifier;

    /**
     * @param servers Describes the servers.
     * @param menus Asks a server for its menus.
     * @param commands Has a server act.
     * @param notifier Tells the dashboards.
     */

    public ServerController(ServerService servers, MenuService menus, ServerCommandService commands, ChangeNotifier notifier) {
        this.servers = servers;
        this.menus = menus;
        this.commands = commands;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/servers", "SERVERS").handle(this::handleList));
        routes.add(Route.staff(HttpMethod.GET, "/v1/servers/{server}", "SERVER").handle(this::handleShow));
        routes.add(Route.staff(HttpMethod.GET, "/v1/servers/{server}/ui", "SERVER_UI").requires(Role.Permission.READ).handle(this::handleMenus));
        routes.add(Route.staff(HttpMethod.POST, "/v1/servers/{server}/drain", "DRAIN").requires(Role.Permission.DRAIN).regional().then(notifier::announce)
                .handle(this::handleDrain));
        routes.add(Route.staff(HttpMethod.POST, "/v1/servers/{server}/notice", "NOTICE").requires(Role.Permission.NOTICE).regional()
                .then(notifier::announce).handle(this::handleNotice));
    }

    /**
     * @param context The request.
     * @return Every registered server.
     */

    private MessageResponse handleList(ApiContext context) {
        return context.getPage().cut(servers.getServers());
    }

    /**
     * @param context The request.
     * @return One server.
     */

    private MessageResponse handleShow(ApiContext context) {
        return servers.getServer(context.getRequest().getId("server"));
    }

    /**
     * @param context The request.
     * @return The menus one server adds to its players' game.
     */

    private MessageResponse handleMenus(ApiContext context) {
        return menus.getMenus(context.getRequest().getId("server"));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleDrain(ApiContext context) {
        context.getAudit().setReason(ReasonRequest.parseOptional(context.getBody()).reason());
        commands.drain(context.getSql(), context.getStaff(), context.getRequest().getId("server"));
        return new SuccessResponse();
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleNotice(ApiContext context) {
        NoticeRequest request = NoticeRequest.parse(context.getBody());
        context.getAudit().setReason(request.getSummary());
        commands.sendNotice(context.getSql(), context.getStaff(), context.getRequest().getId("server"), request.notice());
        return new SuccessResponse();
    }
}
