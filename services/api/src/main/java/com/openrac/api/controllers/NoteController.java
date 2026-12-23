package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.SuccessResponse;
import com.openrac.api.model.request.NoteRequest;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.moderation.NoteService;

/**
 * Staff notes about players.
 */

public final class NoteController implements Controller {
    private final NoteService notes;
    private final ChangeNotifier notifier;

    /**
     * @param notes Stores the notes.
     * @param notifier Tells the dashboards.
     */

    public NoteController(NoteService notes, ChangeNotifier notifier) {
        this.notes = notes;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.POST, "/v1/players/{player}/notes", "NOTES").requires(Role.Permission.NOTES).then(notifier::announce)
                .handle(this::handleAdd));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleAdd(ApiContext context) {
        NoteRequest request = NoteRequest.parse(context.getBody());
        notes.add(context.getSql(), context.getStaff(), context.getRequest().getId("player"), request.note());
        return new SuccessResponse();
    }
}
