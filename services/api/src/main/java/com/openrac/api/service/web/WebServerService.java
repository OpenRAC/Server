package com.openrac.api.service.web;

import com.openrac.api.model.message.web.WebRosterResponse;
import com.openrac.api.model.message.web.WebServerResponse;
import com.openrac.api.service.network.NetworkService;
import com.openrac.api.system.constants.WebDirectoryConstants;
import com.openrac.api.utils.ServerSnapshots;
import com.openrac.common.database.settings.SettingsDao;
import com.openrac.common.database.web.WebPlayerRow;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.net.packets.model.web.WebClan;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Lists the game servers and the players who let others see them online.
 */

public final class WebServerService {
    private static final Comparator<WebPlayerRow> byName = Comparator.comparing(WebPlayerRow::name, String.CASE_INSENSITIVE_ORDER)
            .thenComparingLong(WebPlayerRow::accountId);
    private final NetworkService network;
    private final WebClanService clans;

    /**
     * @param network Holds the hub's current registrations.
     * @param clans Tells clans with the same tag apart.
     */

    public WebServerService(NetworkService network, WebClanService clans) {
        this.network = network;
        this.clans = clans;
    }

    /**
     * @param viewer Who reads it.
     * @param limit The most servers returned.
     * @param offset How many servers to skip.
     * @return The servers. Everyone counts as a player, but only visible ones are named.
     */

    public List<WebServerResponse> getServers(WebViewer viewer, int limit, int offset) {
        int capacity = new SettingsDao(viewer.getSql()).find().maxPlayers();
        List<ServerSnapshot> servers = network.getServers().stream().skip(offset).limit(limit).toList();
        List<Long> accounts = servers.stream().flatMap(server -> ServerSnapshots.getMembers(server).stream()).map(ServerMember::account)
                .filter(account -> account > 0).distinct().toList();
        loadPlayers(viewer, accounts);

        // Without a known player there is nobody to name a clan for.
        Map<Long, String> clanTags = accounts.stream().anyMatch(account -> viewer.getLoadedPlayer(account) != null) ? findClanTags(viewer) : Map.of();
        return servers.stream().map(server -> new WebServerResponse(ServerSnapshots.getLabel(server), server.region(), server.official(),
                server.players(), capacity, getRoster(viewer, server, clanTags))).toList();
    }

    /**
     * Reads everyone online in bounded batches.
     * @param viewer Who reads it.
     * @param accounts The accounts online.
     */

    private void loadPlayers(WebViewer viewer, List<Long> accounts) {
        for (int start = 0; start < accounts.size(); start += WebDirectoryConstants.ROSTER_BATCH)
            viewer.loadPlayers(accounts.subList(start, Math.min(start + WebDirectoryConstants.ROSTER_BATCH, accounts.size())));
    }

    /**
     * @param viewer Who reads it.
     * @return Every clan member's tag by account.
     */

    private Map<Long, String> findClanTags(WebViewer viewer) {
        Map<Long, String> tags = new HashMap<>();

        for (WebClan clan : viewer.getClans()) {
            // Members without a readable tag have nothing to show.
            String tag = clan.tag().isEmpty() ? "" : clans.getTag(viewer, clan);
            for (long member : clan.members()) tags.put(member, tag);
        }

        return tags;
    }

    /**
     * @param viewer Who reads it.
     * @param server A listed server.
     * @param clanTags Clan tags by account.
     * @return The first players the reader may see there, by name.
     */

    private List<WebRosterResponse> getRoster(WebViewer viewer, ServerSnapshot server, Map<Long, String> clanTags) {
        return ServerSnapshots.getMembers(server).stream().map(ServerMember::account).distinct().map(viewer::getLoadedPlayer).filter(Objects::nonNull)
                .filter(player -> viewer.canSeeProfile(player) && viewer.canSeeLastSeen(player)).sorted(byName).limit(WebDirectoryConstants.MAX_ROSTER)
                .map(player -> WebRosterResponse.of(player, clanTags.getOrDefault(player.accountId(), ""))).toList();
    }
}
