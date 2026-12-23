package com.openrac.api.service.history;

import com.openrac.api.database.Storage;
import com.openrac.api.model.message.PageResponse;
import com.openrac.api.model.message.players.PlayerResponse;
import com.openrac.api.net.http.PageRequest;
import com.openrac.common.database.Sql;
import com.openrac.common.database.players.PlayerDao;
import com.openrac.common.database.players.PlayerRow;
import com.openrac.common.utils.auth.PlayerKeys;

import java.util.List;
import java.util.Locale;

/**
 * Finds players by name, number or key.
 */

public final class PlayerService {
    private final Storage storage;

    /**
     * @param storage Tells a hub database from the in-memory mirror.
     */

    public PlayerService(Storage storage) {
        this.storage = storage;
    }

    /**
     * @param sql The request's transaction.
     * @param text Part of a name, a whole number, or the start of a key or its fingerprint. Empty for everyone.
     * @param page Which part of the list.
     * @return The players that match.
     */

    public PageResponse<PlayerResponse> search(Sql sql, String text, PageRequest page) {
        String term = text.toLowerCase(Locale.ROOT);
        PlayerDao players = new PlayerDao(sql);
        if (!storage.isMemory())
            return page.toResponse(players.search(term, page.getProbe(), page.offset()).stream().map(player -> describe(player, null)).toList());

        // Only PostgreSQL can digest keys inside a query.
        List<PlayerResponse> everyone = players.findAll().stream().map(player -> describe(player, null)).toList();
        return page.cut(everyone.stream().filter(player -> matches(player, term)).toList());
    }

    /**
     * @param player A player.
     * @param lastSeen When it last played, or null to go by its last sign-in.
     * @return It as staff see it, without any credential.
     */

    static PlayerResponse describe(PlayerRow player, String lastSeen) {
        String login = player.login() == null ? null : player.login().toString();
        String fingerprint = player.playerKey() == null ? null : PlayerKeys.hash(player.playerKey());
        return new PlayerResponse(player.id(), player.name(), player.playerKey(), fingerprint, player.created().toString(),
                lastSeen == null ? login : lastSeen);
    }

    /**
     * @param player A player.
     * @param term The search text in lower case.
     * @return Whether it matches.
     */

    private static boolean matches(PlayerResponse player, String term) {
        if (player.username().toLowerCase(Locale.ROOT).contains(term) || Long.toString(player.id()).equals(term)) return true;

        // An older account has neither key nor fingerprint.
        return player.playerKey() != null && (player.playerKey().startsWith(term) || player.fingerprint().startsWith(term));
    }
}
