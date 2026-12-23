package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.SuccessResponse;
import com.openrac.api.model.request.ReasonRequest;
import com.openrac.api.model.request.RoomAddress;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.network.RoomService;
import com.openrac.api.service.network.ServerCommandService;
import com.openrac.common.net.packets.model.party.MatchState;

import java.util.Set;

/**
 * The open rooms, and what staff may do in them.
 */

public final class RoomController implements Controller {
    private static final Set<String> states = Set.of(MatchState.STAGING.name(), MatchState.STARTED.name());

    private final RoomService rooms;
    private final ServerCommandService commands;
    private final ChangeNotifier notifier;

    /**
     * @param rooms Describes the rooms.
     * @param commands Has a server act.
     * @param notifier Tells the dashboards.
     */

    public RoomController(RoomService rooms, ServerCommandService commands, ChangeNotifier notifier) {
        this.rooms = rooms;
        this.commands = commands;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/rooms", "ROOMS").filters("server", "state").handle(this::handleList));
        routes.add(Route.staff(HttpMethod.GET, "/v1/rooms/{room}", "ROOM").handle(this::handleShow));
        routes.add(Route.staff(HttpMethod.POST, "/v1/rooms/{room}/close", "CLOSE_ROOM").requires(Role.Permission.CLOSE_ROOM).regional()
                .then(notifier::announce).handle(this::handleClose));
        routes.add(Route.staff(HttpMethod.POST, "/v1/rooms/{room}/members/{member}/kick", "KICK").requires(Role.Permission.KICK).regional()
                .then(notifier::announce).handle(this::handleKick));
    }

    /**
     * @param context The request.
     * @return The open rooms on one server, or on all.
     */

    private MessageResponse handleList(ApiContext context) {
        String state = context.getFilters().getChoice("state", states);
        return context.getPage().cut(rooms.getRooms(context.getFilters().getId("server"), state));
    }

    /**
     * @param context The request.
     * @return One room and what happened in it.
     */

    private MessageResponse handleShow(ApiContext context) {
        return rooms.getRoom(context.getSql(), context.getRequest().getParameter("room"));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleClose(ApiContext context) {
        RoomAddress room = RoomAddress.parse(context.getRequest().getParameter("room"));
        context.getAudit().setReason(ReasonRequest.parse(context.getBody()).reason());
        commands.closeRoom(context.getSql(), context.getStaff(), room);
        return new SuccessResponse();
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleKick(ApiContext context) {
        RoomAddress room = RoomAddress.parse(context.getRequest().getParameter("room"));
        String member = context.getRequest().getParameter("member");
        context.getAudit().setReason(ReasonRequest.parse(context.getBody()).reason());
        context.getAudit().setTarget(member);
        commands.kick(context.getSql(), context.getStaff(), room, member);
        return new SuccessResponse();
    }
}
