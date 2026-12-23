package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.SuccessResponse;
import com.openrac.api.model.request.RecoveryCancelRequest;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.moderation.RecoveryService;

/**
 * Requests for a new key by players who lost theirs.
 */

public final class RecoveryController implements Controller {
    private final RecoveryService recoveries;
    private final ChangeNotifier notifier;

    /**
     * @param recoveries Asks the hub about them.
     * @param notifier Tells the dashboards.
     */

    public RecoveryController(RecoveryService recoveries, ChangeNotifier notifier) {
        this.recoveries = recoveries;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/recoveries", "RECOVERIES").requires(Role.Permission.READ).handle(this::handleList));
        routes.add(Route.staff(HttpMethod.GET, "/v1/recoveries/{account}", "RECOVERY").requires(Role.Permission.READ).handle(this::handleShow));
        routes.add(Route.staff(HttpMethod.POST, "/v1/recoveries/{account}/cancel", "CANCEL_RECOVERY").requires(Role.Permission.KEYS)
                .then(notifier::announce).handle(this::handleCancel));
    }

    /**
     * @param context The request.
     * @return The requests.
     */

    private MessageResponse handleList(ApiContext context) {
        return context.getPage().toResponse(recoveries.getRecoveries(context.getPage()));
    }

    /**
     * @param context The request.
     * @return One account's request.
     */

    private MessageResponse handleShow(ApiContext context) {
        return recoveries.getRecovery(context.getRequest().getId("account"));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleCancel(ApiContext context) {
        RecoveryCancelRequest request = RecoveryCancelRequest.parse(context.getBody());
        context.getAudit().setReason(request.reason());
        recoveries.cancel(context.getRequest().getId("account"), request.revision());
        return new SuccessResponse();
    }
}
