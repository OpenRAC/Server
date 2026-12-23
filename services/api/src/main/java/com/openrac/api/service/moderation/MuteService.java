package com.openrac.api.service.moderation;

import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.model.message.moderation.MuteResponse;
import com.openrac.api.model.request.MuteRequest;
import com.openrac.api.service.staff.AuthorityService;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.moderation.MuteDao;
import com.openrac.common.database.moderation.MuteRow;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Silences players on every server an operator covers.
 */

public final class MuteService {
    private final AuthorityService authority;

    /**
     * @param authority Decides who may silence whom, and where.
     */

    public MuteService(AuthorityService authority) {
        this.authority = authority;
    }

    /**
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param account The player.
     * @param request What to silence, and for how long.
     * @return The mute. An operator of several servers gets the first of one mute each.
     */

    public MuteResponse issue(Sql sql, StaffPrincipal actor, long account, MuteRequest request) {
        authority.requirePlayer(sql, account);
        authority.requireAuthorityOver(sql, actor, account);
        long now = System.currentTimeMillis();
        long expires = now + Duration.ofSeconds(request.seconds()).toMillis();
        List<MuteRow> mutes = authority.getAppointment(sql, actor.id()).getSanctionScopes().stream()
                .map(scope -> new MuteRow(UUID.randomUUID().toString(), account, request.chat(), request.voice(), request.reason(), actor.id(), now,
                        expires, scope)).toList();
        mutes.forEach(new MuteDao(sql)::insert);
        return new MuteResponse(mutes.getFirst().id(), TimeUtils.toIso(expires));
    }
}
