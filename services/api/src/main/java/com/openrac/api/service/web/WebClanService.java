package com.openrac.api.service.web;

import com.openrac.api.model.message.web.WebClanResponse;
import com.openrac.api.model.message.web.WebPlayerResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.common.net.packets.model.web.WebClan;

import java.util.Objects;

/**
 * Reads clans and the members a reader may see.
 */

public final class WebClanService {
    private static final String ID_PREFIX = "#";

    /**
     * @param viewer Who reads it.
     * @param tag A tag in any case, or "#" and a clan's id.
     * @return The clan.
     */

    public WebClanResponse getClan(WebViewer viewer, String tag) {
        return viewer.getClans().stream().filter(clan -> getTag(viewer, clan).equalsIgnoreCase(tag)).findFirst()
                .map(clan -> describe(viewer, clan)).orElseThrow(ApiException::missing);
    }

    /**
     * @param viewer Who reads it.
     * @param accountId A player.
     * @return Its clan, or null when in none.
     */

    WebClanResponse getClanOf(WebViewer viewer, long accountId) {
        return viewer.getClans().stream().filter(clan -> clan.members().contains(accountId)).findFirst()
                .map(clan -> describe(viewer, clan)).orElse(null);
    }

    /**
     * @param viewer Who reads it.
     * @param clan A clan.
     * @return The clan without its hidden members.
     */

    WebClanResponse describe(WebViewer viewer, WebClan clan) {
        return new WebClanResponse(clan.id(), getTag(viewer, clan), clan.name(), clan.members().stream().map(viewer::getPlayer)
                .filter(Objects::nonNull).filter(viewer::canSeeProfile).map(WebPlayerResponse::of).toList());
    }

    /**
     * @param viewer Who reads it.
     * @param clan A clan.
     * @return A text only this clan answers to, since tags are optional and can repeat.
     */

    String getTag(WebViewer viewer, WebClan clan) {
        long sharing = viewer.getClans().stream().filter(other -> other.tag().equalsIgnoreCase(clan.tag())).count();

        // An empty or repeated tag cannot tell clans apart.
        return clan.tag().isEmpty() || sharing > 1 ? ID_PREFIX + clan.id() : clan.tag();
    }
}
