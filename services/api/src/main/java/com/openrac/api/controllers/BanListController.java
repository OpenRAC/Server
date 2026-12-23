package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.SuccessResponse;
import com.openrac.api.model.request.BanListKeyRequest;
import com.openrac.api.model.request.BanListRequest;
import com.openrac.api.model.request.ReasonRequest;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.AuditRecord;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.moderation.BanListService;
import com.openrac.common.utils.logger.Log;

/**
 * The ban lists of other networks this one follows.
 */

public final class BanListController implements Controller {
    private static final String ISSUER = "issuer";
    private static final String PATH = "/v1/ban-lists";
    private static final String LIST_PATH = PATH + "/{" + ISSUER + "}";

    private final BanListService lists;
    private final ChangeNotifier notifier;

    /**
     * @param lists Keeps the lists.
     * @param notifier Tells the servers and dashboards.
     */

    public BanListController(BanListService lists, ChangeNotifier notifier) {
        this.lists = lists;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(declareRead(PATH, "BAN_LIST_SUBSCRIPTIONS").handle(this::handleList));
        routes.add(declareRead(LIST_PATH + "/status", "BAN_LIST_STATUS").handle(this::handleStatus));
        routes.add(declareRead(LIST_PATH + "/preview", "BAN_LIST_PREVIEW").handle(this::handleEntries));
        routes.add(declareRead(LIST_PATH + "/exceptions", "BAN_LIST_EXCEPTIONS").handle(this::handleExceptions));
        routes.add(declareChange(HttpMethod.POST, PATH, "BAN_LIST_ADD").handle(this::handleAdd));
        routes.add(declareChange(HttpMethod.DELETE, LIST_PATH, "BAN_LIST_REMOVE").handle(this::handleRemove));
        routes.add(declareChange(HttpMethod.PATCH, LIST_PATH, "BAN_LIST_ROTATE").handle(this::handleRotate));
        routes.add(declareChange(HttpMethod.POST, LIST_PATH + "/exceptions", "BAN_LIST_EXEMPT").handle(context -> handleException(context, true)));
        routes.add(declareChange(HttpMethod.DELETE, LIST_PATH + "/exceptions", "BAN_LIST_RESTORE").handle(context -> handleException(context, false)));
        routes.add(declareChange(HttpMethod.POST, "/v1/ban-list-revocations", "BAN_LIST_REVOKE").handle(this::handleRevokeKey));
    }

    /**
     * @param path The path.
     * @param action The audit's name for it.
     * @return The start of a route anyone on the staff may read.
     */

    private static Route.Builder declareRead(String path, String action) {
        return Route.staff(HttpMethod.GET, path, action).requires(Role.Permission.READ);
    }

    /**
     * @param method The verb.
     * @param path The path.
     * @param action The audit's name for it.
     * @return The start of a route that changes what the network follows.
     */

    private Route.Builder declareChange(HttpMethod method, String path, String action) {
        return Route.staff(method, path, action).requires(Role.Permission.SETTINGS)
                .then(BanListController::log, notifier::distribute, notifier::announce);
    }

    /**
     * @param change A committed change, also written where the downloads are logged.
     */

    private static void log(AuditRecord change) {
        Log.info("BAN_LIST_CHANGE action=" + change.getAction() + " target=" + change.getTarget() + " actor=" + change.getActor() + ".");
    }

    /**
     * @param context The request.
     * @return Every list this network follows.
     */

    private MessageResponse handleList(ApiContext context) {
        return context.getPage().cut(lists.getLists(context.getSql(), context.getStaff().role()));
    }

    /**
     * @param context The request.
     * @return How current one list is.
     */

    private MessageResponse handleStatus(ApiContext context) {
        return lists.getStatus(context.getSql(), context.getRequest().getParameter(ISSUER), context.getStaff().role());
    }

    /**
     * @param context The request.
     * @return One list's entries.
     */

    private MessageResponse handleEntries(ApiContext context) {
        return context.getPage().cut(lists.getEntries(context.getSql(), context.getRequest().getParameter(ISSUER)));
    }

    /**
     * @param context The request.
     * @return The players one list does not apply to.
     */

    private MessageResponse handleExceptions(ApiContext context) {
        return context.getPage().cut(lists.getExceptions(context.getSql(), context.getRequest().getParameter(ISSUER)));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleAdd(ApiContext context) {
        BanListRequest request = BanListRequest.parse(context.getBody());
        context.getAudit().setTarget(request.issuer());
        context.getAudit().setReason(request.publicKey() + " " + request.reason());
        lists.add(context.getSql(), request);
        return new SuccessResponse();
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleRemove(ApiContext context) {
        context.getAudit().setReason(ReasonRequest.parse(context.getBody()).reason());
        lists.remove(context.getSql(), context.getRequest().getParameter(ISSUER));
        return new SuccessResponse();
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleRotate(ApiContext context) {
        BanListKeyRequest request = BanListKeyRequest.parsePublisher(context.getBody());
        String issuer = context.getRequest().getParameter(ISSUER);
        String retired = lists.getPublicKey(context.getSql(), issuer);
        context.getAudit().setReason(retired + " -> " + request.key() + " " + request.reason());
        lists.rotate(context.getSql(), issuer, request.key());
        return new SuccessResponse();
    }

    /**
     * @param context The request.
     * @param excepted Whether the list no longer applies to the player.
     * @return A confirmation.
     */

    private MessageResponse handleException(ApiContext context, boolean excepted) {
        BanListKeyRequest request = BanListKeyRequest.parsePlayer(context.getBody());
        context.getAudit().setReason(request.key() + " " + request.reason());
        lists.setException(context.getSql(), context.getRequest().getParameter(ISSUER), request.key(), excepted);
        return new SuccessResponse();
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleRevokeKey(ApiContext context) {
        BanListKeyRequest request = BanListKeyRequest.parsePublisher(context.getBody());
        context.getAudit().setTarget(request.key());
        context.getAudit().setReason(request.reason());
        lists.revokeKey(context.getSql(), request.key());
        return new SuccessResponse();
    }
}
