package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.SuccessResponse;
import com.openrac.api.model.message.web.WebLauncherPollResponse;
import com.openrac.api.model.message.web.WebLauncherResponse;
import com.openrac.api.model.message.web.WebNameResponse;
import com.openrac.api.model.request.web.WebConfirmRequest;
import com.openrac.api.model.request.web.WebEndSessionRequest;
import com.openrac.api.model.request.web.WebPasswordRequest;
import com.openrac.api.model.request.web.WebRegisterRequest;
import com.openrac.api.model.request.web.WebResetRequest;
import com.openrac.api.model.request.web.WebSignInRequest;
import com.openrac.api.net.http.Access;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteHandler;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.web.WebAllowance;
import com.openrac.api.service.web.WebConfirmation;
import com.openrac.api.service.web.WebIssuedSession;
import com.openrac.api.service.web.WebServiceRegistry;
import com.openrac.api.utils.auth.BearerTokens;
import com.openrac.common.database.Sql;
import com.openrac.common.net.packets.model.web.WebReply;

import java.util.function.Function;

/**
 * Registration, sign-in, passwords and sessions of website players. Password work and hub waits run
 * before the transaction.
 */

public final class WebAuthController implements Controller {
    private final WebServiceRegistry services;

    /**
     * @param services The website's services.
     */

    public WebAuthController(WebServiceRegistry services) {
        this.services = services;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.of(HttpMethod.GET, "/v1/web/names/{name:name}", Access.WEBSITE_GUEST, "WEB_NAME").prepare(this::prepareNameCheck));
        routes.add(Route.of(HttpMethod.POST, "/v1/web/register", Access.WEBSITE_GUEST, "WEB_REGISTER").prepare(this::prepareRegistration));
        routes.add(Route.of(HttpMethod.POST, "/v1/web/login", Access.WEBSITE_GUEST, "WEB_LOGIN").prepare(this::prepareSignIn));
        routes.add(Route.of(HttpMethod.POST, "/v1/web/login/launcher", Access.WEBSITE_GUEST, "WEB_LAUNCHER").prepare(this::prepareLauncher));
        // Polling consumes an approval despite using GET.
        routes.add(Route.of(HttpMethod.GET, "/v1/web/login/launcher/{id}", Access.WEBSITE_GUEST, "WEB_POLL").fromWebsite().prepare(this::preparePoll));
        routes.add(Route.of(HttpMethod.POST, "/v1/web/password/reset", Access.WEBSITE_GUEST, "WEB_RESET").prepare(this::prepareReset));
        routes.add(Route.of(HttpMethod.POST, "/v1/web/password", Access.WEBSITE_PLAYER, "WEB_PASSWORD").prepare(this::preparePassword));
        routes.add(Route.of(HttpMethod.POST, "/v1/web/recovery-codes", Access.WEBSITE_PLAYER, "WEB_CODES").prepare(this::prepareRecoveryCodes));
        // Ending a session waits for sign-ins and password changes.
        routes.add(Route.of(HttpMethod.POST, "/v1/web/logout", Access.WEBSITE_PLAYER, "WEB_LOGOUT").serialized().handle(this::handleLogout));
        routes.add(Route.of(HttpMethod.GET, "/v1/web/me/sessions", Access.WEBSITE_PLAYER, "WEB_SESSIONS").handle(this::handleSessions));
        routes.add(Route.of(HttpMethod.DELETE, "/v1/web/me/sessions", Access.WEBSITE_PLAYER, "WEB_END_SESSIONS").serialized().handle(this::handleEndSessions));
    }

    /**
     * @param context The request.
     * @return The state of a name, already read from the hub.
     */

    private RouteHandler prepareNameCheck(ApiContext context) {
        String peer = charge(context, WebAllowance.NAME_CHECK);
        WebNameResponse response = services.getRegistrations().checkName(context.getRequest().getParameter("name"), peer);
        return transaction -> response;
    }

    /**
     * @param context The request.
     * @return The first sign-in of the new account.
     */

    private RouteHandler prepareRegistration(ApiContext context) {
        // Malformed attempts spend the allowance too.
        String peer = charge(context, WebAllowance.REGISTRATION);
        return finish(services.getRegistrations().register(WebRegisterRequest.parse(context.getBody()), peer));
    }

    /**
     * @param context The request.
     * @return The sign-in of an account whose password matched.
     */

    private RouteHandler prepareSignIn(ApiContext context) {
        return finish(services.getSignIns().signIn(WebSignInRequest.parse(context.getBody()), context.getRequest().getNetwork()));
    }

    /**
     * @param context The request.
     * @return The code for the launcher, already known to the hub.
     */

    private RouteHandler prepareLauncher(ApiContext context) {
        context.getBody().requireOnly();
        charge(context, WebAllowance.LAUNCHER_START);
        WebLauncherResponse response = services.getLaunchers().start(context.getRequest().getIp());
        return transaction -> response;
    }

    /**
     * @param context The request.
     * @return The state of a launcher sign-in, or the session it was approved for.
     */

    private RouteHandler preparePoll(ApiContext context) {
        charge(context, WebAllowance.LAUNCHER_POLL);
        String token = BearerTokens.read(context.getRequest().getAuthorization());
        WebReply reply = services.getLaunchers().poll(context.getRequest().getParameter("id"), token);

        // Failed polling cannot reveal another browser's sign-in.
        if (!services.getLaunchers().isApproved(reply)) return transaction -> new WebLauncherPollResponse(reply.result(), null, null);

        return transaction -> services.getLaunchers().complete(transaction.getSql(), reply.account(), context.getRequest().getIp()).toPollResponse();
    }

    /**
     * @param context The request.
     * @return The password change of an account whose recovery code matched.
     */

    private RouteHandler prepareReset(ApiContext context) {
        return finish(services.getCredentials().resetPassword(WebResetRequest.parse(context.getBody()), context.getRequest().getNetwork()));
    }

    /**
     * @param context The request.
     * @return The password change of a confirmed account.
     */

    private RouteHandler preparePassword(ApiContext context) {
        WebPasswordRequest body = WebPasswordRequest.parse(context.getBody());
        WebConfirmation confirmation = services.getConfirmations().confirm(context.getWebSession(), body.oldPassword());
        return finish(services.getCredentials().changePassword(confirmation, body.newPassword()));
    }

    /**
     * @param context The request.
     * @return The new recovery codes of a confirmed account.
     */

    private RouteHandler prepareRecoveryCodes(ApiContext context) {
        WebConfirmRequest body = WebConfirmRequest.parse(context.getBody());
        WebConfirmation confirmation = services.getConfirmations().confirm(context.getWebSession(), body.password());
        return transaction -> services.getCredentials().replaceCodes(transaction.getSql(), confirmation);
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleLogout(ApiContext context) {
        context.getBody().requireOnly();
        services.getSessions().logout(context.getSql(), context.getWebSession());
        return new SuccessResponse();
    }

    /**
     * @param context The request.
     * @return The player's signed-in browsers.
     */

    private MessageResponse handleSessions(ApiContext context) {
        return context.getPage().cut(services.getSessions().getSessions(context.getSql(), context.getWebSession()));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleEndSessions(ApiContext context) {
        WebEndSessionRequest body = WebEndSessionRequest.parse(context.getBody());
        services.getSessions().end(context.getSql(), context.getWebSession(), body.id());
        return new SuccessResponse();
    }

    /**
     * Charges a request to its address before anything else is read.
     * @param context The request.
     * @param allowance What the request is for.
     * @return The network it was charged to.
     */

    private String charge(ApiContext context, WebAllowance allowance) {
        String peer = context.getRequest().getNetwork();
        services.getLimiter().charge(allowance, peer);
        return peer;
    }

    /**
     * @param signIn Signs a proven account in, inside the transaction.
     * @return The same step, which also tells the audit who signed in.
     */

    private static RouteHandler finish(Function<Sql, WebIssuedSession> signIn) {
        return transaction -> {
            WebIssuedSession session = signIn.apply(transaction.getSql());
            transaction.getAudit().setActor(session.accountId());
            return session.toResponse();
        };
    }
}
