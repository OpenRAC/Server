package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.history.ResultService;

/**
 * The results servers signed.
 */

public final class ResultController implements Controller {
    private final ResultService results;

    /**
     * @param results Finds and checks them.
     */

    public ResultController(ResultService results) {
        this.results = results;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/signed-results", "SIGNED_RESULTS").requires(Role.Permission.READ).handle(this::handleList));
        routes.add(Route.staff(HttpMethod.GET, "/v1/signed-results/{result}", "SIGNED_RESULT").requires(Role.Permission.READ).handle(this::handleShow));
        routes.add(Route.staff(HttpMethod.GET, "/v1/signed-results/{result}/receipts", "RESULT_RECEIPTS").requires(Role.Permission.READ)
                .handle(this::handleReceipts));
    }

    /**
     * @param context The request.
     * @return The results without their scoreboards.
     */

    private MessageResponse handleList(ApiContext context) {
        return context.getPage().toResponse(results.getResults(context.getSql(), context.getPage()));
    }

    /**
     * @param context The request.
     * @return One result with its scoreboard and first receipts.
     */

    private MessageResponse handleShow(ApiContext context) {
        return results.getResult(context.getSql(), context.getRequest().getParameter("result"), context.getPage());
    }

    /**
     * @param context The request.
     * @return One result's deliveries.
     */

    private MessageResponse handleReceipts(ApiContext context) {
        return results.getReceipts(context.getSql(), context.getRequest().getParameter("result"), context.getPage());
    }
}
