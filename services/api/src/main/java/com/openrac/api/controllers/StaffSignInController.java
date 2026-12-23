package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.SignInCaller;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.staff.ChallengeResponse;
import com.openrac.api.model.request.SignInCodeRequest;
import com.openrac.api.model.request.SignInRequest;
import com.openrac.api.net.http.Access;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.ApiRequest;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteHandler;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.staff.StaffSignInService;
import com.openrac.api.service.web.WebSessionService;
import com.openrac.api.utils.auth.BearerTokens;
import com.openrac.common.database.Sql;

import java.util.function.Function;

/**
 * Staff sign-in: a password or a website session, then an authenticator code.
 */

public final class StaffSignInController implements Controller {
    private final StaffSignInService signIns;
    private final WebSessionService players;

    /**
     * @param signIns Checks both factors.
     * @param players Knows who is signed in on the website.
     */

    public StaffSignInController(StaffSignInService signIns, WebSessionService players) {
        this.signIns = signIns;
        this.players = players;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.of(HttpMethod.POST, "/v1/auth/login", Access.STAFF_GUEST, "AUTH_LOGIN").prepare(this::prepareLogin));
        routes.add(Route.of(HttpMethod.POST, "/v1/auth/web", Access.STAFF_GUEST, "AUTH_WEB").fromWebsite().handle(this::handleWebsiteLogin));
        routes.add(Route.of(HttpMethod.POST, "/v1/auth/totp", Access.STAFF_GUEST, "AUTH_TOTP").handle(context -> handleCode(context, false)));
        routes.add(Route.of(HttpMethod.POST, "/v1/auth/totp/setup", Access.STAFF_GUEST, "AUTH_TOTP_SETUP").handle(context -> handleCode(context, true)));
    }

    /**
     * Compares the password before the transaction.
     * @param context The request.
     * @return What issues the challenge inside it.
     */

    private RouteHandler prepareLogin(ApiContext context) {
        SignInRequest request = SignInRequest.parse(context.getBody());
        Function<Sql, ChallengeResponse> completion = signIns.begin(context.getSql(), request, getCaller(context));
        return transaction -> completion.apply(transaction.getSql());
    }

    /**
     * @param context The request, with a website session instead of a password.
     * @return The challenge.
     */

    private MessageResponse handleWebsiteLogin(ApiContext context) {
        context.getBody().requireOnly();
        String token = BearerTokens.read(context.getRequest().getAuthorization());
        return signIns.begin(context.getSql(), players.resolve(context.getSql(), token).account(), getCaller(context));
    }

    /**
     * @param context The request.
     * @param enrolling Whether the code proves a new authenticator.
     * @return The session.
     */

    private MessageResponse handleCode(ApiContext context, boolean enrolling) {
        return signIns.finish(context.getSql(), SignInCodeRequest.parse(context.getBody()), getCaller(context), enrolling);
    }

    /**
     * @param context The request.
     * @return Who sent it. The audit names the account as soon as it is known.
     */

    private static SignInCaller getCaller(ApiContext context) {
        ApiRequest request = context.getRequest();
        return new SignInCaller(request.getIp(), request.getNetwork(), context.getAudit()::setActor);
    }
}
