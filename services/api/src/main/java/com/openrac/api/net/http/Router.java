package com.openrac.api.net.http;

import com.google.gson.JsonElement;
import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.model.auth.WebSession;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.common.database.Sql;
import com.openrac.common.database.audit.AuditDao;
import com.openrac.common.database.audit.AuditRow;
import com.openrac.common.database.staff.StaffDao;

/**
 * Takes one request from decoding to its answer: it finds the route, authenticates and authorizes the
 * caller, runs the handler in the request's transaction, masks personal data and writes the audit. It
 * knows no resource by name.
 */

public final class Router {
    private static final String WEBSITE_ACTION_PREFIX = "WEB_";

    private final Storage storage;
    private final RouteTable routes;
    private final StaffAuthenticator staff;
    private final WebsiteAuthenticator website;

    /**
     * @param storage The administrative database.
     * @param routes What the controllers declared.
     * @param staff Resolves staff sessions.
     * @param website Resolves player sessions.
     */

    public Router(Storage storage, RouteTable routes, StaffAuthenticator staff, WebsiteAuthenticator website) {
        this.storage = storage;
        this.routes = routes;
        this.staff = staff;
        this.website = website;
    }

    /**
     * @param call The request as received.
     * @return Its answer. Nothing it does throws.
     */

    public ApiResponse handle(HttpCall call) {
        ApiContext context = null;
        try {
            context = new ApiContext(new ApiRequest(call, routes));
            checkShape(context.getRequest());
            Route route = context.getRoute();
            if (route.getAccess() == Access.OPEN) return ApiResponse.success(route.getHandler().handle(context));

            checkSender(context.getRequest());
            storage.refresh();
            return perform(context);
        } catch (ApiException problem) {
            return fail(call, context, problem);
        } catch (RuntimeException unavailable) {
            return fail(call, context, ApiException.unavailable());
        }
    }

    /**
     * Answers a request the transport already refused.
     * @param call What is known of the request.
     * @param problem Why it was refused.
     * @return The audited failure.
     */

    public ApiResponse reject(HttpCall call, ApiException problem) {
        return fail(call, null, problem);
    }

    /**
     * Keeps filters on reads and bodies on changes.
     * @param request A decoded request.
     */

    private static void checkShape(ApiRequest request) {
        boolean misplaced = request.getRoute().isMutation() ? !request.getFilters().isEmpty() : request.hasContent();
        if (misplaced) throw ApiException.invalid();
    }

    /**
     * Refuses changes a browser could be tricked into sending.
     * @param request A decoded request.
     */

    private void checkSender(ApiRequest request) {
        Route route = request.getRoute();
        // Approvals and sign-ins from the website name its origin.
        if (route.isFromWebsite()) website.checkOrigin(request);

        // Forms and links cannot set a custom header.
        if (route.isMutation() && !route.getAccess().isWebsite() && !request.isAdministrative())
            throw new ApiException(403, "ADMIN_HEADER_REQUIRED", "Missing administrative request header.");
    }

    /**
     * Runs the route's steps around one transaction.
     * @param context A request that may proceed.
     * @return The committed answer.
     */

    private ApiResponse perform(ApiContext context) {
        Route route = context.getRoute();
        // Website filters are public, so a bad one fails before the session.
        if (route.getAccess().isWebsite()) {
            context.getAudit().setAction(WEBSITE_ACTION_PREFIX + route.getMethod());
            checkFilters(context);
        }

        RouteHandler handler = prepare(context);
        ApiResponse[] response = new ApiResponse[1];
        storage.getSql().transaction(sql -> response[0] = commit(context, handler, sql));

        // Nothing may follow from a change that rolled back.
        route.getEffects().forEach(effect -> effect.accept(context.getAudit()));
        return response[0];
    }

    /**
     * Does a route's slow work before any connection is held.
     * @param context The request.
     * @return What runs inside the transaction.
     */

    private RouteHandler prepare(ApiContext context) {
        Route route = context.getRoute();
        // Most routes have nothing to prepare.
        if (route.getPreparation() == null) return route.getHandler();

        context.setSql(storage.getSql());
        authenticate(context);
        return route.getPreparation().prepare(context);
    }

    /**
     * Authenticates, answers and audits inside the transaction.
     * @param context The request.
     * @param handler What answers it.
     * @param sql The transaction.
     * @return The answer, sent once the transaction commits.
     */

    private ApiResponse commit(ApiContext context, RouteHandler handler, Sql sql) {
        Route route = context.getRoute();
        context.setSql(sql);
        if (route.isSerialized()) new StaffDao(sql).lock();
        // A prepared route authenticated before its slow work.
        if (route.getPreparation() == null) authenticate(context);

        MessageResponse message = handler.handle(context);
        JsonElement tree = message.toTree();
        // Website answers never hold administrative records.
        if (route.getAccess() == Access.STAFF) mask(context, tree);

        record(context, sql, AuditRow.OK);
        return ApiResponse.success(message, tree);
    }

    /**
     * Resolves the caller, then lets the route name the audit entry.
     * @param context The request, with its transaction or the pool.
     */

    private void authenticate(ApiContext context) {
        Route route = context.getRoute();
        switch (route.getAccess()) {
            case STAFF -> context.setStaff(staff.authenticate(context));
            case WEBSITE_PLAYER -> context.setWebSession(website.authenticate(context));
            case WEBSITE_VISITOR -> {
                boolean anonymous = context.getRequest().getAuthorization().isEmpty();
                context.setWebSession(anonymous ? WebSession.getVisitor() : website.authenticate(context));
            }
            default -> {
                // Guests have no session yet.
            }
        }
        // Only a signed-in caller learns which paths exist.
        if (!route.isKnown()) throw ApiException.missing();

        context.getAudit().setAction(route.getAction());
        context.getAudit().setTarget(context.getRequest().getTarget());
        if (route.getAccess() == Access.STAFF) authorize(context);
    }

    /**
     * @param context A request from an authenticated operator.
     */

    private void authorize(ApiContext context) {
        Route route = context.getRoute();
        StaffPrincipal principal = context.getStaff();
        checkFilters(context);
        // A regional appointment cannot exercise global administration.
        if (route.isMutation() && !route.isRegional()) staff.requireNetworkWide(context);
        if (route.getPermission() != null) principal.role().require(route.getPermission());

        // A change its handler refuses still keeps the reason given.
        context.getAudit().setReason(context.getBody().getReason());
    }

    /**
     * @param context A request whose filters its route must know.
     */

    private static void checkFilters(ApiContext context) {
        Route route = context.getRoute();
        // Administrative reveal switches have no meaning on the website.
        if (route.getAccess().isWebsite() && context.getFilters().isRevealing()) throw ApiException.invalid();

        context.getFilters().requireOnly(route.getFilters());
    }

    /**
     * @param context A request answered for an operator.
     * @param tree The answer, masked in place.
     */

    private static void mask(ApiContext context, JsonElement tree) {
        PersonalData policy = new PersonalData(context.getStaff().role(), context.getFilters().isRevealing());
        policy.apply(tree);
        if (policy.isRevealed()) context.getAudit().reveal();
    }

    /**
     * Records changes and privileged reads, each in its own entry.
     * @param context The request.
     * @param sql Its transaction, or the pool after a failure.
     * @param result OK, or the code it failed with.
     */

    private static void record(ApiContext context, Sql sql, String result) {
        AuditRecord audit = context.getAudit();
        AuditDao entries = new AuditDao(sql);
        if (context.getRoute().isMutation())
            entries.insert(new AuditRow(audit.getActor(), audit.getAction(), audit.getTarget(), audit.getReason(), result, audit.getIp()));
        // The action read is the reveal's reason.
        if (audit.isRevealed())
            entries.insert(new AuditRow(audit.getActor(), "REVEAL", audit.getTarget(), audit.getAction(), result, audit.getIp()));
    }

    /**
     * Audits a refusal outside the transaction that rolled back.
     * @param call The request as received.
     * @param context The decoded request, or null when decoding failed.
     * @param problem The public error.
     * @return The failure, or an unavailable service when even the audit fails.
     */

    private ApiResponse fail(HttpCall call, ApiContext context, ApiException problem) {
        try {
            if (context != null) record(context, storage.getSql(), problem.code);
            else if (!call.method().equals(HttpMethod.GET.name()))
                new AuditDao(storage.getSql()).insert(new AuditRow("ANONYMOUS", "INVALID_REQUEST", "", "", problem.code, call.ip()));
            return ApiResponse.failure(problem);
        } catch (RuntimeException unavailable) {
            return ApiResponse.failure(ApiException.unavailable());
        }
    }
}
