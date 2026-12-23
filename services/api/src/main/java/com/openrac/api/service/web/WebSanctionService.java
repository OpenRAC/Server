package com.openrac.api.service.web;

import com.openrac.api.model.message.web.WebAppealReceiptResponse;
import com.openrac.api.model.message.web.WebAppealResponse;
import com.openrac.api.model.message.web.WebSanctionResponse;
import com.openrac.api.model.request.web.WebAppealRequest;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.web.WebAppealRow;
import com.openrac.common.database.web.WebSanctionDao;
import com.openrac.common.database.web.WebSanctionRow;

import java.util.List;
import java.util.UUID;

/**
 * Shows players their own bans and mutes, and takes one appeal against each.
 */

public final class WebSanctionService {

    /**
     * @param viewer The signed-in player.
     * @return Every sanction it ever had, newest first.
     */

    public List<WebSanctionResponse> getSanctions(WebViewer viewer) {
        return findSanctions(viewer).stream().map(this::describe).toList();
    }

    /**
     * @param viewer The signed-in player.
     * @return The sanctions that apply now, newest first.
     */

    List<WebSanctionResponse> getActiveSanctions(WebViewer viewer) {
        return getSanctions(viewer).stream().filter(WebSanctionResponse::active).toList();
    }

    /**
     * Files an appeal.
     * @param viewer The signed-in player.
     * @param request The sanction and the player's words.
     * @return The appeal's number.
     */

    public WebAppealReceiptResponse appeal(WebViewer viewer, WebAppealRequest request) {
        // Another player's sanction looks unknown.
        WebSanctionRow sanction = findSanctions(viewer).stream().filter(row -> row.id().equals(request.sanction())).findFirst()
                .orElseThrow(ApiException::missing);

        // Staff read one appeal per sanction.
        if (sanction.appeal() != null) throw WebErrors.alreadyAppealed();

        String id = UUID.randomUUID().toString();
        new WebSanctionDao(viewer.getSql()).insertAppeal(
                new WebAppealRow(id, sanction.id(), viewer.getAccountId(), System.currentTimeMillis(), request.message(), ""));
        return new WebAppealReceiptResponse(id);
    }

    /**
     * @param viewer The signed-in player.
     * @return Its sanctions, newest first.
     */

    private List<WebSanctionRow> findSanctions(WebViewer viewer) {
        return new WebSanctionDao(viewer.getSql()).findByAccount(viewer.getAccountId(), viewer.getOwn().playerKey());
    }

    /**
     * @param sanction A sanction of the reader.
     * @return The sanction as its target reads it.
     */

    private WebSanctionResponse describe(WebSanctionRow sanction) {
        // A permanent sanction names no end.
        String expiresAt = sanction.isPermanent() ? null : TimeUtils.toIso(sanction.expires());
        return new WebSanctionResponse(sanction.id(), sanction.kind(), sanction.scope(), sanction.reason(), TimeUtils.toIso(sanction.issued()),
                sanction.chat(), sanction.voice(), sanction.isActive(System.currentTimeMillis()), expiresAt, describe(sanction.appeal()));
    }

    /**
     * @param appeal The reader's appeal, or null.
     * @return The appeal as its author reads it, or null.
     */

    private WebAppealResponse describe(WebAppealRow appeal) {
        // Most sanctions are never appealed.
        if (appeal == null) return null;

        return new WebAppealResponse(appeal.id(), appeal.sanctionId(), appeal.accountId(), appeal.message(), TimeUtils.toIso(appeal.issued()),
                appeal.decision());
    }
}
