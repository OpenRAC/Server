package com.openrac.api.service.moderation;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.model.message.moderation.AppealFiledResponse;
import com.openrac.api.model.message.moderation.AppealResponse;
import com.openrac.api.model.request.AppealDecisionRequest;
import com.openrac.api.model.request.AppealRequest;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.PageRequest;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.moderation.AppealDao;
import com.openrac.common.database.moderation.AppealRow;
import com.openrac.common.database.moderation.BanDao;
import com.openrac.common.database.moderation.BanRow;
import com.openrac.common.database.moderation.MuteDao;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Takes appeals against bans and mutes, and decides them.
 */

public final class AppealService {
    private static final String ACCEPTED = "ACCEPT ";
    private static final String DENIED = "DENY ";

    /**
     * @param sql The request's transaction.
     * @param page Which part of the list.
     * @return Every appeal, the latest first, and one more when there are.
     */

    public List<AppealResponse> getAppeals(Sql sql, PageRequest page) {
        return new AppealDao(sql).findAll(page.getProbe(), page.offset()).stream().map(AppealService::describe).toList();
    }

    /**
     * Writes an appeal down for a banned player, who cannot sign in to send one.
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param request What the player says.
     * @return The appeal's number.
     */

    public AppealFiledResponse file(Sql sql, StaffPrincipal actor, AppealRequest request) {
        BanRow ban = new BanDao(sql).find(request.ban());
        if (ban == null || ban.revoked() != null) throw ApiException.missing();

        String id = UUID.randomUUID().toString();
        new AppealDao(sql).insert(new AppealRow(id, request.ban(), actor.id(), System.currentTimeMillis(), request.message(), null));
        return new AppealFiledResponse(id);
    }

    /**
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param request The decision.
     */

    public void decide(Sql sql, StaffPrincipal actor, AppealDecisionRequest request) {
        actor.role().require(Role.Permission.BAN_PERMANENT);
        AppealDao appeals = new AppealDao(sql);
        String sanction = appeals.findUndecided(request.id());
        if (sanction == null) throw ApiException.missing();

        long now = System.currentTimeMillis();
        appeals.updateDecision(request.id(), (request.accepted() ? ACCEPTED : DENIED) + request.reason(), actor.id(), now);
        if (!request.accepted()) return;

        // An appeal may contest either a ban or a mute.
        new BanDao(sql).revoke(sanction, now);
        new MuteDao(sql).end(sanction, now);
    }

    /**
     * @param appeal An appeal.
     * @return It as staff see it.
     */

    private static AppealResponse describe(AppealRow appeal) {
        return new AppealResponse(appeal.id(), appeal.sanction(), appeal.actor(), appeal.message(), TimeUtils.toIso(appeal.issued()),
                Objects.requireNonNullElse(appeal.decision(), ""));
    }
}
