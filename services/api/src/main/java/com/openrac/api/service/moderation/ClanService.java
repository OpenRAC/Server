package com.openrac.api.service.moderation;

import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.model.message.social.ClanResponse;
import com.openrac.api.model.request.ClanModerationRequest;
import com.openrac.api.net.http.PageRequest;
import com.openrac.api.service.staff.AuthorityService;
import com.openrac.common.database.Sql;
import com.openrac.common.net.packets.model.social.ClanSummary;
import com.openrac.common.net.packets.model.social.SocialOperation;

import java.util.List;

/**
 * Shows clans to staff, and moderates them.
 */

public final class ClanService {
    private final SocialHubService hub;
    private final AuthorityService authority;

    /**
     * @param hub Keeps the clans.
     * @param authority Decides who may act on whom.
     */

    public ClanService(SocialHubService hub, AuthorityService authority) {
        this.hub = hub;
        this.authority = authority;
    }

    /**
     * @param page Which part of the list.
     * @return The clans, and one more when there are.
     */

    public List<ClanResponse> getClans(PageRequest page) {
        return hub.list(SocialOperation.CLANS, page).clans().stream().map(ClanService::describe).toList();
    }

    /**
     * @param id A clan.
     * @return It as staff see it.
     */

    public ClanResponse getClan(long id) {
        return describe(find(id));
    }

    /**
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param id The clan.
     * @param request What to do about it.
     */

    public void moderate(Sql sql, StaffPrincipal actor, long id, ClanModerationRequest request) {
        // Disbanding a clan concerns everyone in it.
        List<Long> affected = request.operation() == SocialOperation.DISBAND ? find(id).members() : List.of(request.member());
        affected.forEach(account -> authority.requireAuthorityOver(sql, actor, account));
        hub.change(request.operation(), id, request.revision(), request.member());
    }

    /**
     * @param id A clan.
     * @return It as the hub knows it.
     */

    private ClanSummary find(long id) {
        return hub.find(SocialOperation.CLAN, id).clans().getFirst();
    }

    /**
     * @param clan A clan as the hub knows it.
     * @return It as staff see it.
     */

    private static ClanResponse describe(ClanSummary clan) {
        return new ClanResponse(clan.id(), clan.name(), clan.revision(), clan.leader(), clan.members(), clan.noticeRevision(), clan.notice());
    }
}
