package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.request.SettingsRequest;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.staff.SettingsService;

/**
 * The settings every server follows.
 */

public final class SettingsController implements Controller {
    private static final String AUDIT_TARGET = "LOBBY";

    private final SettingsService settings;
    private final ChangeNotifier notifier;

    /**
     * @param settings Keeps them.
     * @param notifier Tells the servers and dashboards.
     */

    public SettingsController(SettingsService settings, ChangeNotifier notifier) {
        this.settings = settings;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/settings", "SETTINGS").handle(this::handleShow));
        routes.add(Route.staff(HttpMethod.PATCH, "/v1/settings", "UPDATE_SETTINGS").requires(Role.Permission.SETTINGS).structures("limits")
                .then(notifier::distribute, notifier::announce).handle(this::handleUpdate));
    }

    /**
     * @param context The request.
     * @return The settings in force.
     */

    private MessageResponse handleShow(ApiContext context) {
        return settings.getSettings(context.getSql());
    }

    /**
     * @param context The request.
     * @return The settings from now on.
     */

    private MessageResponse handleUpdate(ApiContext context) {
        SettingsRequest request = SettingsRequest.parse(context.getBody());
        context.getAudit().setTarget(AUDIT_TARGET);
        context.getAudit().setReason(String.join(",", context.getBody().getNames()));
        return settings.update(context.getSql(), request);
    }
}
